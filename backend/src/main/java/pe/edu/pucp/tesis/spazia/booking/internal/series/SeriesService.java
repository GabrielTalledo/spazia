package pe.edu.pucp.tesis.spazia.booking.internal.series;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.booking.internal.Policy;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.booking.internal.series.SeriesStore.Occurrence;
import pe.edu.pucp.tesis.spazia.booking.internal.series.SeriesStore.Series;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Reservas recurrentes (FE-04, R5, R7, R23): cada fecha dentro de la ventana de anticipación pasa por la vía normal de reserva
 * (política y exclusión, INV-04) y publica su propia confirmación; las de fuera quedan pendientes. Un choque se informa, no
 * detiene a las demás.
 */
@Service
class SeriesService {

    /** Ocurrencia cancelable o conservada, con su motivo ({@code past} o {@code cancel_deadline_passed}). */
    record Kept(Occurrence occurrence, String reason) {
    }

    record Cancellation(List<Occurrence> cancelled, List<Kept> kept) {
    }

    private final SeriesStore store;
    private final BookingStore bookings;
    private final ReservationService reservations;
    private final SpaceDirectory spaces;
    private final TransactionTemplate tx;
    private final AuditTrail audit;
    private final MeterRegistry meters;
    private final Clock clock;

    SeriesService(SeriesStore store, BookingStore bookings, ReservationService reservations, SpaceDirectory spaces,
                  TransactionTemplate tx, AuditTrail audit, MeterRegistry meters, Clock clock) {
        this.store = store;
        this.bookings = bookings;
        this.reservations = reservations;
        this.spaces = spaces;
        this.tx = tx;
        this.audit = audit;
        this.meters = meters;
        this.clock = clock;
    }

    /** Crea la serie e informa creadas, conflictos y pendientes; 409 {@code series_no_occurrence} si ninguna es posible. */
    Series create(UUID spaceId, UUID userId, SeriesRule rule) {
        spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
        List<LocalDate> dates = rule.dates();
        Instant now = clock.instant();
        UUID id = UUID.randomUUID();
        List<Occurrence> made = ReservationService.retrying(() -> tx.execute(s -> {
            store.insert(id, spaceId, userId, rule, now);
            Instant window = now.plus(Duration.ofDays(bookings.policy(spaceId).maxAdvanceDays()));
            List<Occurrence> out = new ArrayList<>();
            for (LocalDate day : dates) {
                Instant from = rule.startsAt(day);
                Instant to = from.plus(Duration.ofMinutes(rule.durationMinutes()));
                Occurrence pending = new Occurrence(id, day, from, to, "pending", null, null);
                Occurrence o = from.isAfter(window) ? pending : attempt(spaceId, userId, rule, pending, now);
                store.insert(o, spaceId);
                out.add(o);
            }
            if (out.stream().allMatch(o -> "conflict".equals(o.status()))) {
                throw new BookingException(409, "series_no_occurrence",
                        "Ninguna fecha de la serie se puede reservar. Revisa el horario y las condiciones del espacio.");
            }
            audit.user("reservation_series.create", "reservation_series", id, spaceId, userId, null);
            return out;
        }));
        made.stream().filter(o -> "conflict".equals(o.status())).forEach(o -> meters.counter("booking.series.conflicts").increment());
        return store.find(spaceId, id, false).orElseThrow();
    }

    /** Intenta reservar una ocurrencia pendiente: queda {@code created} o {@code conflict} con el motivo del rechazo. */
    Occurrence attempt(UUID spaceId, UUID userId, SeriesRule rule, Occurrence o, Instant now) {
        try {
            ReservationRow r = reservations.book(spaceId, userId, o.startsAt(), o.endsAt(),
                    rule.partySize() == null ? 1 : rule.partySize(), o.seriesId(), now);
            return new Occurrence(o.seriesId(), o.occursOn(), o.startsAt(), o.endsAt(), "created", r.reservationId(), null);
        } catch (BookingException e) {
            return new Occurrence(o.seriesId(), o.occursOn(), o.startsAt(), o.endsAt(), "conflict", null,
                    e.code() == null ? "conflict" : e.code());
        }
    }

    /** Cancela las fechas futuras que la política aún admite; conserva e informa las pasadas y las que ya pasaron el plazo (R7). */
    Cancellation cancel(UUID spaceId, UUID seriesId, UUID userId) {
        return ReservationService.retrying(() -> tx.execute(s -> {
            Series series = store.find(spaceId, seriesId, true).filter(x -> x.userId().equals(userId))
                    .orElseThrow(() -> new BookingException(404, null, null));
            if (!"active".equals(series.status())) {
                throw new BookingException(409, "series_not_active", "Esta reserva recurrente ya no está vigente.");
            }
            Instant now = clock.instant();
            Policy policy = bookings.policy(spaceId);
            Cancellation out = new Cancellation(new ArrayList<>(), new ArrayList<>());
            for (Occurrence o : store.occurrences(seriesId)) {
                if ("created".equals(o.status()) || "pending".equals(o.status())) {
                    cancel(spaceId, o, policy, now, out);
                }
            }
            store.markCancelled(seriesId, now);
            audit.user("reservation_series.cancel", "reservation_series", seriesId, spaceId, userId, null);
            return out;
        }));
    }

    private void cancel(UUID spaceId, Occurrence o, Policy policy, Instant now, Cancellation out) {
        if (!o.startsAt().isAfter(now)) {
            out.kept().add(new Kept(o, "past"));
            return;
        }
        if (o.reservationId() != null) {
            ReservationRow r = bookings.find(spaceId, o.reservationId(), true).orElseThrow();
            if ("confirmed".equals(r.status())) {
                if (now.isAfter(r.startsAt().minus(Duration.ofMinutes(policy.cancelDeadlineMinutes())))) {
                    out.kept().add(new Kept(o, "cancel_deadline_passed"));
                    return;
                }
                reservations.free(r, ReservationCancelled.CancelledBy.USER, now);
            }
        }
        Occurrence cancelled = new Occurrence(o.seriesId(), o.occursOn(), o.startsAt(), o.endsAt(), "cancelled", null, null);
        store.update(cancelled);
        out.cancelled().add(cancelled);
    }
}
