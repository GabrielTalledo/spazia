package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.booking.ClosureCommands;
import pe.edu.pucp.tesis.spazia.booking.ReservationCommands;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Puertos de reserva, cancelación y cierre para el asistente (SPEC-028 §2.2, FE-203 a FE-205, INV-04): la validación previa repite
 * las reglas de la API sin escribir y la ejecución reusa los servicios de siempre, de modo que la franja la sigue decidiendo el EXCLUDE.
 */
@Service
class BookingCommandsService implements ReservationCommands, ClosureCommands {

    private final ReservationService reservations;
    private final ClosureService closures;
    private final BookingStore store;
    private final SpaceDirectory spaces;
    private final java.time.Clock clock;

    BookingCommandsService(ReservationService reservations, ClosureService closures, BookingStore store, SpaceDirectory spaces,
                           java.time.Clock clock) {
        this.reservations = reservations;
        this.closures = closures;
        this.store = store;
        this.spaces = spaces;
        this.clock = clock;
    }

    @Override
    public void previewCreate(UUID spaceId, UUID userId, Instant from, Instant to, int party) {
        translated(() -> {
            SpaceProfile space = spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
            Policy policy = store.policy(spaceId);
            Instant now = clock.instant();
            ReservationRules.check(policy, space, from, to, party, now);
            if (store.countActive(userId, spaceId, now) >= policy.maxActivePerUser()) {
                throw new BookingException(409, "policy_max_active", "Ya tienes el máximo de reservas activas en este espacio.");
            }
            ZoneId zone = space.timezone();
            LocalDate day = from.atZone(zone).toLocalDate();
            if (store.countInRange(userId, spaceId, day.atStartOfDay(zone).toInstant(), day.plusDays(1).atStartOfDay(zone).toInstant())
                    >= policy.maxPerDayPerUser()) {
                throw new BookingException(409, "policy_max_daily", "Ya reservaste el máximo permitido para ese día.");
            }
            if (store.offerPending(spaceId, userId, from, to) || store.activeOverlaps(spaceId, from, to, false) > 0) {
                throw new BookingException(409, "slot_taken", "La franja ya no está libre.");
            }
            return null;
        });
    }

    @Override
    public UUID create(UUID spaceId, UUID userId, Instant from, Instant to, int party) {
        return translated(() -> reservations.create(spaceId, userId, from, to, party).reservationId());
    }

    @Override
    public Target previewCancel(UUID spaceId, UUID reservationId, UUID actorId, String role) {
        ReservationRow r = translated(() -> reservations.cancellable(spaceId, reservationId, actorId, role, false));
        return new Target(r.reservationId(), r.spaceId(), r.userId(), r.startsAt(), r.endsAt(), r.partySize());
    }

    @Override
    public void cancel(UUID spaceId, UUID reservationId, UUID actorId, String role, String reason) {
        translated(() -> reservations.cancel(spaceId, reservationId, actorId, role, reason));
    }

    @Override
    public int previewClosure(UUID spaceId, Instant from, Instant to, String reason, String description, boolean notify) {
        return translated(() -> {
            spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
            closures.validate(from, to, reason, description);
            if (store.activeOverlaps(spaceId, from, to, notify) > 0) {
                throw new BookingException(409, "closure_conflict", notify
                        ? "Ese horario tiene un evento u otro cierre." : "Ese horario tiene reservas; marca que se avise a las personas.");
            }
            return notify ? store.confirmedOverlaps(spaceId, from, to) : 0;
        });
    }

    @Override
    public UUID createClosure(UUID spaceId, UUID actorId, Instant from, Instant to, String reason, String description, boolean notify) {
        return translated(() -> closures.create(spaceId, actorId, from, to, reason, description, notify).closureId());
    }

    @Override
    public boolean closureExists(UUID spaceId, UUID closureId) {
        return closures.exists(spaceId, closureId);
    }

    /** Traduce el rechazo interno al del puerto, con un mensaje humano y sin códigos. */
    private static <T> T translated(Supplier<T> action) {
        try {
            return action.get();
        } catch (BookingException e) {
            throw new Refused(refusal(e), message(e));
        }
    }

    private static Refusal refusal(BookingException e) {
        String code = e.code() == null ? "" : e.code();
        if (e.status() == 404 || code.equals("reservation_not_active")) {
            return Refusal.NOT_FOUND;
        }
        if (e.status() == 403) {
            return Refusal.FORBIDDEN;
        }
        return switch (code) {
            case "slot_taken", "waitlist_offer_pending" -> Refusal.SLOT_TAKEN;
            case "cancel_deadline_passed" -> Refusal.CANCELLATION_WINDOW;
            case "closure_conflict" -> Refusal.CONFLICT;
            default -> Refusal.POLICY;
        };
    }

    private static String message(BookingException e) {
        if (e.getMessage() != null && !e.getMessage().isBlank()) {
            return e.getMessage();
        }
        if (e.errors() != null && !e.errors().isEmpty()) {
            return e.errors().get(0).message();
        }
        return e.status() == 404 ? "No se encontró lo que se quería cambiar." : "La acción no cumple las reglas del espacio.";
    }
}
