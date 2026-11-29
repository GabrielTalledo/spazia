package pe.edu.pucp.tesis.spazia.booking.internal.suggest;

import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.instant;
import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.utc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.booking.internal.Policy;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationRules;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Sugerencias de otro horario para una reserva (FE-13, R17, R18): hasta tres franjas libres del mismo espacio, de igual duración y
 * dentro de la política, con condición esperada menos severa, de la más cercana a la más lejana en el tiempo. Solo lee: nunca cambia
 * la reserva.
 */
@Service
class SuggestionService {

    record Option(Instant startsAt, Instant endsAt, int severity) {
    }

    /** {@code reason} es {@code ok}, {@code no_forecast} o {@code no_better_slot}. */
    record Result(List<Option> items, Integer currentSeverity, String reason) {
    }

    private record Busy(Instant from, Instant to) {
    }

    private static final int MAX_ITEMS = 3;
    private static final List<String> LEVELS = List.of("low", "moderate", "high", "very_high", "extreme");

    private final BookingStore store;
    private final SpaceDirectory spaces;
    private final ObjectProvider<ExpectedConditionSource> source;
    private final JdbcClient jdbc;
    private final Clock clock;

    SuggestionService(BookingStore store, SpaceDirectory spaces, ObjectProvider<ExpectedConditionSource> source, JdbcClient jdbc,
                      Clock clock) {
        this.store = store;
        this.spaces = spaces;
        this.source = source;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    Result suggest(UUID spaceId, UUID reservationId, UUID userId) {
        ReservationRow r = store.find(spaceId, reservationId, false).filter(x -> x.userId().equals(userId))
                .orElseThrow(() -> new BookingException(404, null, null));
        Instant now = clock.instant();
        if (!"confirmed".equals(r.status()) || !r.startsAt().isAfter(now)) {
            throw new BookingException(409, "reservation_not_active", "Esta reserva ya no está vigente.");
        }
        ExpectedConditionSource forecast = source.getIfAvailable();
        Integer current = forecast == null ? null : severity(forecast, spaceId, r.startsAt(), r.endsAt());
        if (current == null) {
            return new Result(List.of(), null, "no_forecast");
        }
        List<Option> found = new ArrayList<>();
        for (Busy c : candidates(r, now)) {
            Integer level = severity(forecast, spaceId, c.from(), c.to());
            if (level != null && level < current) {
                found.add(new Option(c.from(), c.to(), level));
            }
            if (found.size() == MAX_ITEMS) {
                break;
            }
        }
        return new Result(found, current, found.isEmpty() ? "no_better_slot" : "ok");
    }

    /** Franjas libres y permitidas dentro de la anticipación de la política, ordenadas por cercanía a la reserva. */
    private List<Busy> candidates(ReservationRow r, Instant now) {
        Policy policy = store.policy(r.spaceId());
        SpaceProfile space = spaces.profile(r.spaceId()).orElseThrow(() -> new BookingException(404, null, null));
        ZoneId zone = space.timezone();
        Duration length = Duration.between(r.startsAt(), r.endsAt());
        Instant limit = now.plus(Duration.ofDays(policy.maxAdvanceDays()));
        List<Busy> busy = busy(r.spaceId(), now, limit.plus(length));
        List<Busy> out = new ArrayList<>();
        for (LocalDate day = now.atZone(zone).toLocalDate(); !day.atStartOfDay(zone).toInstant().isAfter(limit); day = day.plusDays(1)) {
            if (dayFull(r, policy, day, zone)) {
                continue;
            }
            Instant end = day.plusDays(1).atStartOfDay(zone).toInstant();
            for (Instant t = day.atStartOfDay(zone).toInstant(); t.isBefore(end); t = t.plus(Duration.ofMinutes(policy.slotMinutes()))) {
                Busy c = new Busy(t, t.plus(length));
                if (t.isAfter(now) && free(busy, c) && allowed(policy, space, c, r.partySize(), now)
                        && !store.offerPending(r.spaceId(), r.userId(), c.from(), c.to())) {
                    out.add(c);
                }
            }
        }
        out.sort(Comparator.comparing((Busy c) -> Duration.between(r.startsAt(), c.from()).abs()).thenComparing(Busy::from));
        return out;
    }

    /** El tope diario de la persona ya se cumple ese día sin contar la reserva que se movería. */
    private boolean dayFull(ReservationRow r, Policy policy, LocalDate day, ZoneId zone) {
        int taken = store.countInRange(r.userId(), r.spaceId(), day.atStartOfDay(zone).toInstant(),
                day.plusDays(1).atStartOfDay(zone).toInstant());
        return taken - (r.startsAt().atZone(zone).toLocalDate().equals(day) ? 1 : 0) >= policy.maxPerDayPerUser();
    }

    private List<Busy> busy(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT lower(slot), upper(slot) FROM calendar_slot
                         WHERE space_id = :s AND status = 'active'
                           AND slot && tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)')
                        """).param("s", spaceId).param("a", utc(from)).param("b", utc(to))
                .query((rs, i) -> new Busy(instant(rs, 1), instant(rs, 2))).list();
    }

    private static boolean free(List<Busy> busy, Busy c) {
        return busy.stream().noneMatch(b -> b.from().isBefore(c.to()) && b.to().isAfter(c.from()));
    }

    private static boolean allowed(Policy policy, SpaceProfile space, Busy c, int party, Instant now) {
        try {
            ReservationRules.check(policy, space, c.from(), c.to(), party, now);
            return true;
        } catch (BookingException e) {
            return false;
        }
    }

    private static Integer severity(ExpectedConditionSource forecast, UUID spaceId, Instant from, Instant to) {
        int level = LEVELS.indexOf(String.valueOf(forecast.expected(spaceId, from, to).level()));
        return level < 0 ? null : level;
    }
}
