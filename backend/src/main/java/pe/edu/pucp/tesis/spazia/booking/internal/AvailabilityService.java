package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.booking.CurrentCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Disponibilidad de un día civil del espacio (FE-01, AP-12): franjas de la política con su estado ({@code free}, {@code reserved},
 * {@code closed}, {@code event}, {@code outside_hours}) y la condición esperada. Una sola consulta por el GiST de la restricción trae
 * las franjas activas del día; la condición esperada solo se pide para franjas abiertas que aún no pasaron.
 */
@Service
class AvailabilityService {

    /** Franja de la respuesta; {@code expected} es nulo fuera del horario o si la franja ya pasó. */
    record Slot(Instant startsAt, Instant endsAt, String status, ExpectedCondition expected) {
    }

    private record Busy(Instant from, Instant to, String kind) {
    }

    private final BookingStore store;
    private final SpaceDirectory spaces;
    private final JdbcClient jdbc;
    private final ObjectProvider<ExpectedConditionSource> expectedSource;
    private final Clock clock;

    AvailabilityService(BookingStore store, SpaceDirectory spaces, JdbcClient jdbc, ObjectProvider<ExpectedConditionSource> expectedSource,
                        Clock clock) {
        this.store = store;
        this.spaces = spaces;
        this.jdbc = jdbc;
        this.expectedSource = expectedSource;
        this.clock = clock;
    }

    /** Valores vigentes para «Ahora» (CAMBIO-021). */
    List<CurrentCondition> current(UUID spaceId) {
        ExpectedConditionSource source = expectedSource.getIfAvailable();
        return source == null ? List.of() : source.current(spaceId);
    }

    Optional<List<Slot>> day(UUID spaceId, LocalDate date) {
        Optional<SpaceProfile> profile = spaces.profile(spaceId);
        if (profile.isEmpty()) {
            return Optional.empty();
        }
        ZoneId zone = profile.get().timezone();
        Instant start = date.atStartOfDay(zone).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(zone).toInstant();
        Duration step = Duration.ofMinutes(store.policy(spaceId).slotMinutes());
        List<Busy> busy = jdbc.sql("""
                        SELECT lower(slot), upper(slot), kind FROM calendar_slot
                         WHERE space_id = :s AND status = 'active'
                           AND slot && tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)')
                        """).param("s", spaceId).param("a", BookingStore.utc(start)).param("b", BookingStore.utc(end))
                .query((rs, i) -> new Busy(BookingStore.instant(rs, 1), BookingStore.instant(rs, 2), rs.getString(3))).list();
        Instant now = clock.instant();
        ExpectedConditionSource source = expectedSource.getIfAvailable();
        List<Slot> slots = new ArrayList<>();
        for (Instant t = start; t.isBefore(end); t = t.plus(step)) {
            Instant next = t.plus(step).isAfter(end) ? end : t.plus(step);
            String status = status(profile.get(), zone, busy, t, next);
            boolean predictable = !"outside_hours".equals(status) && next.isAfter(now);
            ExpectedCondition expected = !predictable ? null
                    : source == null ? ExpectedCondition.insufficient() : source.expected(spaceId, t, next);
            slots.add(new Slot(t, next, status, expected));
        }
        return Optional.of(slots);
    }

    private static String status(SpaceProfile space, ZoneId zone, List<Busy> busy, Instant from, Instant to) {
        if (!space.openingHours().isOpen(from, zone)) {
            return "outside_hours";
        }
        String found = "free";
        for (Busy b : busy) {
            if (b.from().isBefore(to) && b.to().isAfter(from)) {
                switch (b.kind()) {
                    case "closure" -> {
                        return "closed";
                    }
                    case "event" -> found = "event";
                    default -> found = "event".equals(found) ? found : "reserved";
                }
            }
        }
        return found;
    }
}
