package pe.edu.pucp.tesis.spazia.reporting.internal.uvi;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import tools.jackson.databind.ObjectMapper;

/**
 * Pronóstico externo de IUV con copia en {@code official_uvi_forecast} (SPEC-028 §2.2 y §2.3, FE-49): se guarda 6 horas y la fuente se
 * consulta fuera de toda transacción, con 3 s de espera como máximo. Si falla, se omite sin error y sin enseñar una copia vencida. Una
 * fuente caída (plazo agotado o sin conexión) se recuerda unos minutos por (espacio, fecha) para no esperarla en cada apertura; una
 * respuesta inválida llega rápido y no se recuerda, así que la recuperación se ve en la consulta siguiente. Las consultas simultáneas
 * de la misma clave esperan a una sola llamada (un solo vuelo).
 */
@Component
class UviForecasts {

    private static final Logger LOG = LoggerFactory.getLogger(UviForecasts.class);
    private static final Duration MAX_TIMEOUT = Duration.ofSeconds(3);
    private static final int RETENTION_DAYS = 30;
    /** Candados por franjas: acotan la memoria y serializan el refresco de una misma clave. */
    private static final int STRIPES = 32;

    record Forecast(String name, String kind, Instant fetchedAt, Map<Integer, Double> hours) {
    }

    private record Key(UUID spaceId, LocalDate date) {
    }

    private final JdbcClient jdbc;
    private final PublicSpaceQuery spaces;
    private final TransactionTemplate tx;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Duration ttl;
    private final Duration failureTtl;
    private final OfficialUviSource source;
    private final Map<Key, Instant> failedUntil = new ConcurrentHashMap<>();
    private final ReentrantLock[] stripes = new ReentrantLock[STRIPES];

    @Autowired
    UviForecasts(JdbcClient jdbc, PublicSpaceQuery spaces, TransactionTemplate tx, MeterRegistry meters, Clock clock, ObjectMapper json,
                 @Value("${spazia.uvi.source:none}") String kind,
                 @Value("${spazia.uvi.url:}") String url,
                 @Value("${spazia.uvi.timeout:3s}") Duration timeout, @Value("${spazia.uvi.cache-ttl:6h}") Duration ttl,
                 @Value("${spazia.uvi.failure-ttl:5m}") Duration failureTtl) {
        this(jdbc, spaces, tx, meters, clock, ttl, failureTtl,
                HttpUviSource.of(kind, url, timeout.compareTo(MAX_TIMEOUT) < 0 ? timeout : MAX_TIMEOUT, json).orElse(null));
    }

    UviForecasts(JdbcClient jdbc, PublicSpaceQuery spaces, TransactionTemplate tx, MeterRegistry meters, Clock clock, Duration ttl,
                 Duration failureTtl, OfficialUviSource source) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.tx = tx;
        this.meters = meters;
        this.clock = clock;
        this.ttl = ttl;
        this.failureTtl = failureTtl;
        this.source = source;
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    Optional<Forecast> find(UUID spaceId, LocalDate date, ZoneId zone) {
        if (source == null) {
            return Optional.empty();
        }
        Key key = new Key(spaceId, date);
        Optional<Forecast> fresh = fresh(spaceId, date, zone);
        if (fresh.isPresent() || recentlyFailed(key)) {
            return fresh;
        }
        ReentrantLock lock = stripes[Math.floorMod(key.hashCode(), STRIPES)];
        lock.lock();
        try {
            // Quien esperó el candado reutiliza lo que trajo (o el fallo que registró) la consulta anterior.
            fresh = fresh(spaceId, date, zone);
            if (fresh.isPresent() || recentlyFailed(key)) {
                return fresh;
            }
            return fetch(key, zone);
        } finally {
            lock.unlock();
        }
    }

    /** Copia vigente: un día pasado ya no cambia; hoy y mañana se renuevan al vencer la copia. */
    private Optional<Forecast> fresh(UUID spaceId, LocalDate date, ZoneId zone) {
        Optional<Forecast> cached = cached(spaceId, date);
        if (cached.isPresent() && (date.isBefore(LocalDate.ofInstant(clock.instant(), zone))
                || cached.get().fetchedAt().plus(ttl).isAfter(clock.instant()))) {
            return cached;
        }
        return Optional.empty();
    }

    private boolean recentlyFailed(Key key) {
        Instant until = failedUntil.get(key);
        return until != null && until.isAfter(clock.instant());
    }

    private Optional<Forecast> fetch(Key key, ZoneId zone) {
        UUID spaceId = key.spaceId();
        LocalDate date = key.date();
        var card = spaces.card(spaceId).orElse(null);
        if (card == null || card.latitude() == null || card.longitude() == null) {
            return Optional.empty();
        }
        try {
            Map<Integer, Double> hours = source.hourly(card.latitude(), card.longitude(), date, zone);
            Instant now = clock.instant();
            tx.executeWithoutResult(status -> save(spaceId, date, hours, now));
            failedUntil.remove(key);
            return Optional.of(new Forecast(source.name(), source.kind(), now, hours));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException e) {
            meters.counter("spazia_uvi_source_failures_total").increment();
            if (e instanceof HttpTimeoutException || e instanceof ConnectException || e.getCause() instanceof ConnectException) {
                Instant now = clock.instant();
                failedUntil.values().removeIf(until -> !until.isAfter(now));
                failedUntil.put(key, now.plus(failureTtl));
            }
            LOG.warn("Fuente de IUV omitida: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** La copia de fechas de hace más de 30 días se borra cada madrugada (SPEC-028 §2.3). */
    @Scheduled(cron = "${spazia.uvi.purge-cron:0 25 3 * * *}", zone = "America/Lima")
    void purge() {
        jdbc.sql("DELETE FROM official_uvi_forecast WHERE forecast_for < ?")
                .param(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC).minusDays(RETENTION_DAYS)).update();
    }

    private Optional<Forecast> cached(UUID spaceId, LocalDate date) {
        Map<Integer, Double> hours = new LinkedHashMap<>();
        Forecast[] head = new Forecast[1];
        jdbc.sql("SELECT hour, uv_index, source, source_kind, fetched_at FROM official_uvi_forecast "
                        + "WHERE space_id = ? AND forecast_for = ? ORDER BY hour")
                .param(spaceId).param(date)
                .query(rs -> {
                    hours.put(rs.getInt("hour"), rs.getDouble("uv_index"));
                    head[0] = new Forecast(rs.getString("source"), rs.getString("source_kind"),
                            rs.getObject("fetched_at", OffsetDateTime.class).toInstant(), hours);
                });
        return Optional.ofNullable(head[0]);
    }

    private void save(UUID spaceId, LocalDate date, Map<Integer, Double> hours, Instant fetchedAt) {
        jdbc.sql("DELETE FROM official_uvi_forecast WHERE space_id = ? AND forecast_for = ?").param(spaceId).param(date).update();
        hours.forEach((hour, value) -> jdbc.sql("""
                        INSERT INTO official_uvi_forecast (space_id, forecast_for, hour, uv_index, source, source_kind, fetched_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (space_id, forecast_for, hour) DO UPDATE SET uv_index = EXCLUDED.uv_index,
                            source = EXCLUDED.source, source_kind = EXCLUDED.source_kind, fetched_at = EXCLUDED.fetched_at""")
                .param(spaceId).param(date).param(hour.shortValue()).param(BigDecimal.valueOf(value)).param(source.name())
                .param(source.kind()).param(fetchedAt.atOffset(ZoneOffset.UTC)).update());
    }
}
