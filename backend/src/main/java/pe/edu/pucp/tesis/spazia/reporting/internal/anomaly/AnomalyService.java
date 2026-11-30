package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Anomalías de un espacio (SPEC-028 R1 a R3): la tarea diaria las persiste y la consulta lee lo guardado y calcula el día en curso sin
 * guardarlo. Implementa {@link Anomalies}, por donde las lee la herramienta T-17, para que API y asistente respondan lo mismo.
 */
@Service
class AnomalyService implements Anomalies {

    private static final String OCCUPANCY = "occupancy";

    private final AnomalyStore store;
    private final SpaceDirectory spaces;
    private final ReadingsView readings;
    private final MeterRegistry meters;
    private final Clock clock;
    private final double robustThreshold;
    private final int baselineDays;
    private final Duration retention;

    AnomalyService(AnomalyStore store, SpaceDirectory spaces, ReadingsView readings, MeterRegistry meters, Clock clock,
                   @Value("${spazia.anomalies.robust-score-threshold:3.5}") double robustThreshold,
                   @Value("${spazia.anomalies.profile-days:28}") int baselineDays,
                   @Value("${spazia.anomalies.retention-days:400}") int retentionDays) {
        this.store = store;
        this.spaces = spaces;
        this.readings = readings;
        this.meters = meters;
        this.clock = clock;
        this.robustThreshold = robustThreshold;
        this.baselineDays = baselineDays;
        this.retention = Duration.ofDays(retentionDays);
    }

    @Override
    public AnomalyList find(UUID spaceId, String variable, LocalDate from, LocalDate to, int limit) {
        List<AnomalyStore.Row> rows = rows(spaceId, variable, from, to, null);
        return new AnomalyList(describe(spaceId, rows.stream().limit(Math.max(0, limit)).toList()), rows.size());
    }

    /** Todos los episodios del rango de fechas locales, del más reciente al más antiguo; fechas nulas: los últimos 7 días. */
    List<AnomalyStore.Row> rows(UUID spaceId, String variable, LocalDate from, LocalDate to, Rule rule) {
        ZoneId zone = spaces.timezone(spaceId);
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate last = to == null ? today : to;
        LocalDate first = from == null ? last.minusDays(6) : from;
        Instant start = first.atStartOfDay(zone).toInstant();
        Instant end = last.plusDays(1).atStartOfDay(zone).toInstant();
        Instant todayStart = today.atStartOfDay(zone).toInstant();
        List<AnomalyStore.Row> rows = new ArrayList<>(
                store.find(spaceId, variable, start, end.isBefore(todayStart) ? end : todayStart));
        if (!first.isAfter(today) && !last.isBefore(today)) {
            rows.addAll(detect(spaceId, variable, today, zone));
        }
        Set<String> enabled = spaces.enabledVariables(spaceId).keySet();
        return rows.stream().filter(r -> enabled.contains(r.variable()))
                .filter(r -> rule == null || r.episode().rule() == rule)
                .sorted(Comparator.<AnomalyStore.Row, Instant>comparing(r -> r.episode().start())
                        .thenComparing(AnomalyStore.Row::anomalyId).reversed())
                .toList();
    }

    /** Guarda los episodios del día local; repetirlo no duplica. */
    void scan(UUID spaceId, LocalDate day) {
        for (AnomalyStore.Row row : detect(spaceId, null, day, spaces.timezone(spaceId))) {
            if (store.save(row)) {
                meters.counter("spazia_anomalies_detected_total", "rule", row.episode().rule().code()).increment();
            }
        }
    }

    /** Retención de las anomalías guardadas (SPEC-028 §2.3). */
    void purgeExpired() {
        store.purge(clock.instant().minus(retention));
    }

    private List<AnomalyStore.Row> detect(UUID spaceId, String code, LocalDate day, ZoneId zone) {
        Instant start = day.atStartOfDay(zone).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(zone).toInstant();
        List<AnomalyStore.Row> out = new ArrayList<>();
        for (EnabledVariable v : spaces.enabledVariables(spaceId).values()) {
            if (OCCUPANCY.equals(v.code()) || code != null && !code.equals(v.code())) {
                continue;
            }
            List<ReadingsView.Minute> series = readings.minutes(spaceId, v.code(), start.minus(1, ChronoUnit.MINUTES), end);
            if (series.isEmpty()) {
                continue;
            }
            List<ReadingsView.Minute> baseline = readings.minutes(spaceId, v.code(),
                    day.minusDays(baselineDays).atStartOfDay(zone).toInstant(), start);
            AnomalyEngine.detect(series, baseline, v, zone, start, robustThreshold)
                    .forEach(e -> out.add(AnomalyStore.Row.of(spaceId, v.code(), e)));
        }
        return out;
    }

    /** Episodios con unidad, rótulo y explicación; los usan la ruta y el puerto, por eso coinciden (R3). */
    List<Anomaly> describe(UUID spaceId, List<AnomalyStore.Row> rows) {
        ZoneId zone = spaces.timezone(spaceId);
        Map<String, EnabledVariable> variables = spaces.enabledVariables(spaceId);
        return rows.stream().map(r -> {
            AnomalyEngine.Episode e = r.episode();
            EnabledVariable v = variables.get(r.variable());
            String unit = v == null ? null : spaces.variableUnit(v.variableId());
            return new Anomaly(r.anomalyId(), r.spaceId(), r.variable(), unit, e.rule(), AnomalyTexts.label(e.rule()), e.start(),
                    e.end(), e.minutes(), e.observed(), e.reference(), e.threshold(), AnomalyTexts.explain(e, v, unit, zone));
        }).toList();
    }
}
