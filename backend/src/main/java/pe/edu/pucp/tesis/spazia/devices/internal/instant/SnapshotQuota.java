package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Cuota de vistas instantáneas por persona y espacio (FE-103, INV-15, SPEC-024 R6): 6 en la última hora móvil y 20 en el día de
 * America/Lima. Cuenta las filas de {@code snapshot_request} (índice {@code ix_snapshot_request_quota}) bajo un candado de transacción
 * por persona y espacio, así dos pedidos simultáneos no superan el tope. Los rechazos sin conteo operativo no consumen cuota.
 */
@Component
class SnapshotQuota {

    static final ZoneId LIMA = ZoneId.of("America/Lima");

    record Usage(int hourUsed, int hourLimit, int dayUsed, int dayLimit, Instant resetsAt, Optional<Instant> hourOldest,
                 Instant nextDay) {
    }

    private record Counts(int hour, int day, OffsetDateTime oldest) {
    }

    private final JdbcClient jdbc;
    private final int perHour;
    private final int perDay;

    SnapshotQuota(JdbcClient jdbc, @Value("${spazia.devices.snapshot.quota.per-hour:6}") int perHour,
                  @Value("${spazia.devices.snapshot.quota.per-day:20}") int perDay) {
        this.jdbc = jdbc;
        this.perHour = perHour;
        this.perDay = perDay;
    }

    /** Serializa los pedidos de la misma persona en el mismo espacio hasta el fin de la transacción. */
    void lock(UUID userId, UUID spaceId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param("snapshot/" + userId + "/" + spaceId).query().listOfRows();
    }

    Usage usage(UUID userId, UUID spaceId, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, LIMA);
        Instant dayStart = today.atStartOfDay(LIMA).toInstant();
        Instant nextDay = today.plusDays(1).atStartOfDay(LIMA).toInstant();
        Instant hourAgo = now.minus(Duration.ofHours(1));
        Counts c = jdbc.sql("""
                SELECT count(*) FILTER (WHERE requested_at > :hour),
                       count(*) FILTER (WHERE requested_at >= :day),
                       min(requested_at) FILTER (WHERE requested_at > :hour)
                FROM snapshot_request
                WHERE requested_by = :user AND space_id = :space AND requested_at >= :since AND outcome <> 'not_operational'
                """).param("hour", utc(hourAgo)).param("day", utc(dayStart)).param("user", userId).param("space", spaceId)
                .param("since", utc(dayStart.isBefore(hourAgo) ? dayStart : hourAgo))
                .query((rs, i) -> new Counts(rs.getInt(1), rs.getInt(2), rs.getObject(3, OffsetDateTime.class))).single();
        Optional<Instant> oldest = Optional.ofNullable(c.oldest()).map(OffsetDateTime::toInstant);
        Instant resets = oldest.map(o -> o.plus(Duration.ofHours(1))).filter(r -> r.isBefore(nextDay)).orElse(nextDay);
        return new Usage(c.hour(), perHour, c.day(), perDay, resets, oldest, nextDay);
    }

    /** Espera antes de poder pedir otra vista, o vacío si hay cupo en ambas ventanas. */
    static Optional<Duration> retryAfter(Usage u, Instant now) {
        boolean hourFull = u.hourUsed() >= u.hourLimit();
        boolean dayFull = u.dayUsed() >= u.dayLimit();
        if (!hourFull && !dayFull) {
            return Optional.empty();
        }
        Duration wait = Duration.ZERO;
        if (hourFull) {
            wait = Duration.between(now, u.hourOldest().orElse(now).plus(Duration.ofHours(1)));
        }
        if (dayFull) {
            Duration toDay = Duration.between(now, u.nextDay());
            wait = toDay.compareTo(wait) > 0 ? toDay : wait;
        }
        return Optional.of(wait.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : wait);
    }

    /**
     * Ventanas cuya mitad cruza el pedido que se va a registrar: el aviso sale una sola vez por ventana, cuando el uso pasa de la
     * mitad (la cuarta vista de 6 en la hora; la undécima de 20 en el día).
     */
    static List<String> halfCrossed(Usage before) {
        List<String> windows = new ArrayList<>(2);
        if (before.hourUsed() == before.hourLimit() / 2) {
            windows.add("hour");
        }
        if (before.dayUsed() == before.dayLimit() / 2) {
            windows.add("day");
        }
        return windows;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
