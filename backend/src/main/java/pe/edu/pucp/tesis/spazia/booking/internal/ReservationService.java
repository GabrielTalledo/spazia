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
public class ReservationService {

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
        spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
        Instant now = clock.instant();
        return retrying(() -> tx.execute(s -> book(spaceId, userId, from, to, party, null, now)));
    }

    /**
     * Vía única de inserción de una reserva (política, cuotas, ofertas vigentes y {@code EXCLUDE}); la usan la reserva directa, cada
     * ocurrencia de una serie y la aceptación de una oferta (SPEC-025 §2.3). Debe llamarse dentro de una transacción: un rechazo lanza
     * {@link BookingException} sin haber escrito nada, de modo que quien llama puede capturarlo y seguir (series, R5).
     */
    public ReservationRow book(UUID spaceId, UUID userId, Instant from, Instant to, int party, UUID seriesId, Instant now) {
        return book(spaceId, userId, from, to, party, seriesId, now, false);
    }

    /**
     * Reserva de una oferta aceptada (R12): la misma vía, que además admite una franja ya empezada y sin terminar, porque una
     * liberación por ausencia la ofrece después de su inicio (DPR-084).
     */
    public ReservationRow bookOffered(UUID spaceId, UUID userId, Instant from, Instant to, Instant now) {
        return book(spaceId, userId, from, to, 1, null, now, true);
    }

    private ReservationRow book(UUID spaceId, UUID userId, Instant from, Instant to, int party, UUID seriesId, Instant now,
                                boolean startedAllowed) {
        SpaceProfile space = spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
        if (!store.reservable(spaceId)) {
            throw new BookingException(409, "space_not_reservable", "Este espacio no admite reservas.");
        }
        Policy policy = store.policy(spaceId);
        ReservationRules.check(policy, space, from, to, party, now, startedAllowed);
        return insert(spaceId, userId, from, to, party, policy, space.timezone(), now, seriesId);
    }

    private ReservationRow insert(UUID spaceId, UUID userId, Instant from, Instant to, int party, Policy policy, ZoneId zone, Instant now,
                                  UUID seriesId) {
        store.lockUser(spaceId, userId);
        store.lockOffers(spaceId, false);
        if (store.countActive(userId, spaceId, now) >= policy.maxActivePerUser()) {
            throw new BookingException(409, "policy_max_active",
                    "Alcanzaste el máximo de reservas activas permitido en este espacio. Cancela una para reservar otra.");
        }
        LocalDate day = from.atZone(zone).toLocalDate();
        if (store.countInRange(userId, spaceId, day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant())
                >= policy.maxPerDayPerUser()) {
            throw new BookingException(409, "policy_max_daily", "Ya reservaste el máximo permitido para ese día.");
        }
        if (store.offerPending(spaceId, userId, from, to)) {
            throw new BookingException(409, "waitlist_offer_pending",
                    "Ese horario está ofrecido a otra persona de la lista de espera. Elige otro o únete a la lista.");
        }
        UUID slotId = UUID.randomUUID();
        if (!store.insertSlot(slotId, spaceId, "reservation", from, to)) {
            throw new BookingException(409, "slot_taken", "Ese horario ya no está disponible. Elige otro.");
        }
        UUID id = UUID.randomUUID();
        store.insertReservation(id, spaceId, slotId, userId, from, to, party, seriesId, now);
        events.publishEvent(new ReservationConfirmed(UUID.randomUUID(), id, spaceId, userId, from, to, party, now));
        return store.find(spaceId, id, false).orElseThrow();
    }

    /** Cancela y libera la franja al instante; {@code user} solo sus reservas y antes del plazo (FE-03). */
    ReservationRow cancel(UUID spaceId, UUID reservationId, UUID actorId, String role) {
        return cancel(spaceId, reservationId, actorId, role, null);
    }

    /** Igual, con el motivo opcional que llega al correo de cancelación (FE-201, SPEC-028 R13). */
    ReservationRow cancel(UUID spaceId, UUID reservationId, UUID actorId, String role, String reason) {
        return retrying(() -> tx.execute(s -> {
            ReservationRow r = cancellable(spaceId, reservationId, actorId, role, true);
            boolean staff = !"user".equals(role);
            Instant now = clock.instant();
            free(r, staff ? ReservationCancelled.CancelledBy.OPERATOR : ReservationCancelled.CancelledBy.USER, now, reason);
            Map<String, Object> detail = detail(staff, r);
            detail.put("with_reason", reason != null);
            audit.user("reservation.cancel", "reservation", reservationId, spaceId, actorId, detail);
            return store.find(spaceId, reservationId, false).orElseThrow();
        }));
    }

    /** Reserva vigente que la persona puede cancelar ahora; lanza {@link BookingException} sin escribir (validación previa). */
    ReservationRow cancellable(UUID spaceId, UUID reservationId, UUID actorId, String role, boolean lock) {
        Policy policy = store.policy(spaceId);
        ReservationRow r = store.find(spaceId, reservationId, lock).orElseThrow(() -> new BookingException(404, null, null));
        boolean staff = !"user".equals(role);
        if (!staff && !r.userId().equals(actorId)) {
            throw new BookingException(403, null, null);
        }
        if (!"confirmed".equals(r.status())) {
            throw new BookingException(409, "reservation_not_active", "Esta reserva ya no está vigente.");
        }
        if (!staff && clock.instant().isAfter(r.startsAt().minus(Duration.ofMinutes(policy.cancelDeadlineMinutes())))) {
            throw new BookingException(409, "cancel_deadline_passed",
                    "Ya pasó el plazo para cancelar esta reserva. Comunícate con el personal del espacio.");
        }
        return r;
    }

    /**
     * Cancela una reserva vigente ya bloqueada, libera su franja y publica el hecho; lo usan la cancelación y las series (R7).
     * Debe llamarse dentro de una transacción.
     */
    public void free(ReservationRow r, ReservationCancelled.CancelledBy by, Instant now) {
        free(r, by, now, null);
    }

    private void free(ReservationRow r, ReservationCancelled.CancelledBy by, Instant now, String reason) {
        store.markCancelled(r.reservationId(), now, reason);
        store.setSlotStatus(r.spaceId(), r.slotId(), "cancelled");
        events.publishEvent(new ReservationCancelled(UUID.randomUUID(), r.reservationId(), r.spaceId(), r.userId(), r.startsAt(),
                r.endsAt(), by, reason, now));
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
    public static <T> T retrying(java.util.function.Supplier<T> action) {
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
