package pe.edu.pucp.tesis.spazia.booking.internal;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled;
import pe.edu.pucp.tesis.spazia.booking.ReservationConfirmed;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Reglas de reserva, cancelación y asistencia (RF-10, FE-02, FE-03, INV-04). La política se valida en el servidor antes de tocar la
 * base; el solape lo decide el {@code EXCLUDE} (409 {@code slot_taken}). Un interbloqueo {@code 40P01} se reintenta de forma acotada
 * (X-10); la cancelación libera la franja en la misma transacción.
 */
@Service
class ReservationService {

    private static final int MAX_ATTEMPTS = 4;

    private final BookingStore store;
    private final SpaceDirectory spaces;
    private final TransactionTemplate tx;
    private final AuditTrail audit;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    ReservationService(BookingStore store, SpaceDirectory spaces, TransactionTemplate tx, AuditTrail audit, Clock clock,
                       ApplicationEventPublisher events) {
        this.events = events;
        this.store = store;
        this.spaces = spaces;
        this.tx = tx;
        this.audit = audit;
        this.clock = clock;
    }

    ReservationRow create(UUID spaceId, UUID userId, Instant from, Instant to, int party) {
        SpaceProfile space = spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
        Policy policy = store.policy(spaceId);
        Instant now = clock.instant();
        ReservationRules.check(policy, space, from, to, party, now);
        return retrying(() -> tx.execute(s -> insert(spaceId, userId, from, to, party, policy, space.timezone(), now)));
    }

    private ReservationRow insert(UUID spaceId, UUID userId, Instant from, Instant to, int party, Policy policy, ZoneId zone, Instant now) {
        store.lockUser(spaceId, userId);
        if (store.countActive(userId, spaceId, now) >= policy.maxActivePerUser()) {
            throw new BookingException(409, "policy_max_active",
                    "Alcanzaste el máximo de reservas activas permitido en este espacio. Cancela una para reservar otra.");
        }
        LocalDate day = from.atZone(zone).toLocalDate();
        if (store.countInRange(userId, spaceId, day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant())
                >= policy.maxPerDayPerUser()) {
            throw new BookingException(409, "policy_max_daily", "Ya reservaste el máximo permitido para ese día.");
        }
        UUID slotId = UUID.randomUUID();
        if (!store.insertSlot(slotId, spaceId, "reservation", from, to)) {
            throw new BookingException(409, "slot_taken", "Ese horario ya no está disponible. Elige otro.");
        }
        UUID id = UUID.randomUUID();
        store.insertReservation(id, spaceId, slotId, userId, from, to, party);
        events.publishEvent(new ReservationConfirmed(UUID.randomUUID(), id, spaceId, userId, from, to, party, now));
        return store.find(spaceId, id, false).orElseThrow();
    }

    /** Cancela y libera la franja al instante; {@code user} solo sus reservas y antes del plazo (FE-03). */
    ReservationRow cancel(UUID spaceId, UUID reservationId, UUID actorId, String role) {
        Policy policy = store.policy(spaceId);
        return retrying(() -> tx.execute(s -> {
            ReservationRow r = store.find(spaceId, reservationId, true).orElseThrow(() -> new BookingException(404, null, null));
            boolean staff = !"user".equals(role);
            if (!staff && !r.userId().equals(actorId)) {
                throw new BookingException(403, null, null);
            }
            if (!"confirmed".equals(r.status())) {
                throw new BookingException(409, "reservation_not_active", "Esta reserva ya no está vigente.");
            }
            Instant now = clock.instant();
            if (!staff && now.isAfter(r.startsAt().minus(Duration.ofMinutes(policy.cancelDeadlineMinutes())))) {
                throw new BookingException(409, "cancel_deadline_passed",
                        "Ya pasó el plazo para cancelar esta reserva. Comunícate con el personal del espacio.");
            }
            store.markCancelled(reservationId, now);
            store.setSlotStatus(spaceId, r.slotId(), "cancelled");
            events.publishEvent(new ReservationCancelled(UUID.randomUUID(), reservationId, spaceId, r.userId(), r.startsAt(), r.endsAt(),
                    staff ? ReservationCancelled.CancelledBy.OPERATOR : ReservationCancelled.CancelledBy.USER, null, now));
            audit.user("reservation.cancel", "reservation", reservationId, spaceId, actorId, detail(staff, r));
            return store.find(spaceId, reservationId, false).orElseThrow();
        }));
    }

    /** Registra la asistencia (personal): solo una reserva vigente, una vez y antes de que termine. */
    ReservationRow checkIn(UUID spaceId, UUID reservationId, UUID actorId) {
        return retrying(() -> tx.execute(s -> {
            ReservationRow r = store.find(spaceId, reservationId, true).orElseThrow(() -> new BookingException(404, null, null));
            Instant now = clock.instant();
            if (!"confirmed".equals(r.status()) || r.checkedInAt() != null || !now.isBefore(r.endsAt())) {
                throw new BookingException(409, "check_in_not_allowed", "No se puede registrar la asistencia de esta reserva.");
            }
            store.markCheckedIn(reservationId, now);
            audit.user("reservation.check_in", "reservation", reservationId, spaceId, actorId, detail(true, r));
            return store.find(spaceId, reservationId, false).orElseThrow();
        }));
    }

    private static Map<String, Object> detail(boolean staff, ReservationRow r) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("by_staff", staff);
        d.put("starts_at", r.startsAt().toString());
        return d;
    }

    /** Reintenta ante interbloqueo (40P01) o fallo de serialización (40001), de forma acotada (X-10). */
    private static <T> T retrying(java.util.function.Supplier<T> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return action.get();
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS || !isTransient(e)) {
                    throw e;
                }
                try {
                    Thread.sleep(10L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static boolean isTransient(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && ("40P01".equals(sql.getSQLState()) || "40001".equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }
}
