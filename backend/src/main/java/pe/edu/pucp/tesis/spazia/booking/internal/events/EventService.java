package pe.edu.pucp.tesis.spazia.booking.internal.events;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.EventRegistrationChanged;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore.EventRow;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore.Registration;

/**
 * Eventos con cupo e inscripción (FE-10, R1–R4). Un evento ocupa su franja en {@code calendar_slot} (INV-04); la inscripción suma el
 * contador en la misma sentencia que comprueba el cupo, así que el aforo no se excede ni con solicitudes simultáneas.
 */
@Service
class EventService {

    /** Datos editables de un evento; {@code capacity} nulo significa sin cupo. */
    record Draft(Instant startsAt, Instant endsAt, String title, String description, boolean isPublic, Integer capacity, boolean open) {
    }

    private final EventStore events;
    private final BookingStore store;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher publisher;
    private final AuditTrail audit;
    private final MeterRegistry meters;
    private final Clock clock;

    EventService(EventStore events, BookingStore store, TransactionTemplate tx, ApplicationEventPublisher publisher, AuditTrail audit,
                 MeterRegistry meters, Clock clock) {
        this.events = events;
        this.store = store;
        this.tx = tx;
        this.publisher = publisher;
        this.audit = audit;
        this.meters = meters;
        this.clock = clock;
    }

    EventRow create(UUID spaceId, UUID actorId, Draft d) {
        return tx.execute(s -> {
            UUID slotId = UUID.randomUUID();
            if (!store.insertSlot(slotId, spaceId, "event", d.startsAt(), d.endsAt())) {
                throw new BookingException(409, "slot_taken", "Ese horario ya está ocupado por una reserva, un cierre u otro evento.");
            }
            UUID id = UUID.randomUUID();
            events.insert(id, spaceId, slotId, d.title(), d.description(), d.isPublic(), d.capacity(), d.open());
            audit.user("event.create", "event", id, spaceId, actorId, null);
            return events.find(spaceId, id, false).orElseThrow();
        });
    }

    EventRow update(UUID spaceId, UUID eventId, UUID actorId, Draft d) {
        try {
            return tx.execute(s -> {
                EventRow e = events.find(spaceId, eventId, true).filter(x -> "active".equals(x.slotStatus()))
                        .orElseThrow(() -> new BookingException(404, null, null));
                if (!d.startsAt().equals(e.startsAt()) || !d.endsAt().equals(e.endsAt())) {
                    events.moveSlot(spaceId, e.slotId(), d.startsAt(), d.endsAt());
                }
                if (!events.update(spaceId, eventId, d.title(), d.description(), d.isPublic(), d.capacity(), d.open())) {
                    throw new BookingException(409, "capacity_below_registered",
                            "El cupo no puede ser menor que las personas ya inscritas o con una oferta vigente.");
                }
                audit.user("event.update", "event", eventId, spaceId, actorId, null);
                return events.find(spaceId, eventId, false).orElseThrow();
            });
        } catch (DataIntegrityViolationException ex) {
            throw new BookingException(409, "slot_taken", "Ese horario ya está ocupado por una reserva, un cierre u otro evento.");
        }
    }

    /** Inscribe a la persona (R1–R3); el evento privado no existe para el rol {@code user}. */
    Registration register(UUID spaceId, UUID eventId, UUID userId, boolean staff) {
        Registration r = ReservationService.retrying(() -> tx.execute(s -> {
            EventRow e = visible(spaceId, eventId, staff);
            Instant now = clock.instant();
            if (!now.isBefore(e.startsAt())) {
                throw new BookingException(409, "event_started", "El evento ya empezó; no admite inscripciones.");
            }
            if (events.hasActive(eventId, userId)) {
                throw new BookingException(409, "already_registered", "Ya estás inscrito en este evento.");
            }
            if (!events.takeSeat(spaceId, eventId)) {
                throw e.registrationOpen() ? new BookingException(409, "event_full",
                        "El evento ya no tiene cupo. Puedes unirte a la lista de espera.")
                        : new BookingException(409, "registration_closed", "La inscripción a este evento está cerrada.");
            }
            UUID id = UUID.randomUUID();
            if (!events.insertRegistration(id, eventId, spaceId, userId, now)) {
                throw new BookingException(409, "already_registered", "Ya estás inscrito en este evento.");
            }
            publisher.publishEvent(new EventRegistrationChanged(UUID.randomUUID(), id, spaceId, eventId, userId,
                    EventRegistrationChanged.Change.REGISTERED, e.title(), e.startsAt(), now));
            return events.registration(id).orElseThrow();
        }));
        meters.counter("booking.event.registrations", "result", "registered").increment();
        return r;
    }

    /** Cancela la inscripción propia antes del inicio y libera el cupo para la lista de espera (R4). */
    Registration cancel(UUID spaceId, UUID eventId, UUID registrationId, UUID userId) {
        return tx.execute(s -> {
            Registration r = events.registration(spaceId, eventId, registrationId, true).filter(x -> x.userId().equals(userId))
                    .orElseThrow(() -> new BookingException(404, null, null));
            EventRow e = events.find(spaceId, eventId, false).orElseThrow(() -> new BookingException(404, null, null));
            Instant now = clock.instant();
            if (!"registered".equals(r.status())) {
                throw new BookingException(409, "already_cancelled", "Esta inscripción ya estaba cancelada.");
            }
            if (!now.isBefore(e.startsAt())) {
                throw new BookingException(409, "event_started", "El evento ya empezó; la inscripción no se puede cancelar.");
            }
            events.cancelRegistration(registrationId, now);
            events.freeSeat(spaceId, eventId);
            publisher.publishEvent(new EventRegistrationChanged(UUID.randomUUID(), registrationId, spaceId, eventId, userId,
                    EventRegistrationChanged.Change.CANCELLED, e.title(), e.startsAt(), now));
            return events.registration(registrationId).orElseThrow();
        });
    }

    /** Evento vigente del espacio; el privado solo lo ve el personal (404 para {@code user}). */
    EventRow visible(UUID spaceId, UUID eventId, boolean staff) {
        return events.find(spaceId, eventId, false).filter(e -> "active".equals(e.slotStatus()) && (staff || e.isPublic()))
                .orElseThrow(() -> new BookingException(404, null, null));
    }
}
