package pe.edu.pucp.tesis.spazia.booking.internal.waitlist;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.EventRegistrationChanged;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.Policy;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationRules;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore.EventRow;
import pe.edu.pucp.tesis.spazia.booking.internal.waitlist.WaitlistStore.Entry;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Unirse, aceptar y salir de la lista de espera (FE-05, R8, R12, R13). Aceptar una franja usa la vía normal de reserva (INV-04) y
 * un evento convierte su asiento retenido; la entrada bloqueada hace que dos aceptaciones simultáneas den una sola reserva. Un
 * rechazo de la política no consume la oferta.
 */
@Service
class WaitlistService {

    private final WaitlistStore store;
    private final WaitlistOffers offers;
    private final BookingStore bookings;
    private final EventStore events;
    private final ReservationService reservations;
    private final SpaceDirectory spaces;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher publisher;
    private final MeterRegistry meters;
    private final Clock clock;

    WaitlistService(WaitlistStore store, WaitlistOffers offers, BookingStore bookings, EventStore events,
                    ReservationService reservations, SpaceDirectory spaces, TransactionTemplate tx, ApplicationEventPublisher publisher,
                    MeterRegistry meters, Clock clock) {
        this.store = store;
        this.offers = offers;
        this.bookings = bookings;
        this.events = events;
        this.reservations = reservations;
        this.spaces = spaces;
        this.tx = tx;
        this.publisher = publisher;
        this.meters = meters;
        this.clock = clock;
    }

    /** Espera una plaza de un evento lleno; el privado no existe para quien no es del personal. */
    Entry joinEvent(UUID spaceId, UUID userId, UUID eventId, boolean staff) {
        return tx.execute(s -> {
            EventRow e = events.find(spaceId, eventId, false).filter(x -> "active".equals(x.slotStatus()) && (staff || x.isPublic()))
                    .orElseThrow(() -> new BookingException(404, null, null));
            Instant now = clock.instant();
            requireEnabled(bookings.policy(spaceId));
            if (!now.isBefore(e.startsAt())) {
                throw started();
            }
            if (e.capacity() == null || e.registered() + e.held() < e.capacity()) {
                throw new BookingException(409, "seats_available", "El evento todavía tiene cupo: inscríbete directamente.");
            }
            return add(spaceId, userId, eventId, null, null, now);
        });
    }

    /** Espera una franja ocupada que la política permitiría reservar. */
    Entry joinSlot(UUID spaceId, UUID userId, Instant from, Instant to) {
        SpaceProfile space = spaces.profile(spaceId).orElseThrow(() -> new BookingException(404, null, null));
        return tx.execute(s -> {
            Instant now = clock.instant();
            Policy policy = bookings.policy(spaceId);
            requireEnabled(policy);
            if (from.isBefore(now)) {
                throw started();
            }
            ReservationRules.check(policy, space, from, to, 1, now);
            if (!store.occupied(spaceId, from, to) && !bookings.offerPending(spaceId, userId, from, to)) {
                throw new BookingException(409, "slot_available", "Ese horario está libre: resérvalo directamente.");
            }
            return add(spaceId, userId, null, from, to, now);
        });
    }

    private Entry add(UUID spaceId, UUID userId, UUID eventId, Instant from, Instant to, Instant now) {
        UUID id = UUID.randomUUID();
        if (!store.insert(id, spaceId, userId, eventId, from, to, now)) {
            throw new BookingException(409, "already_waiting", "Ya estás en esa lista de espera.");
        }
        return store.find(spaceId, id, false).orElseThrow();
    }

    /** Acepta la oferta propia; repetirlo devuelve el mismo resultado. */
    Entry accept(UUID spaceId, UUID entryId, UUID userId) {
        return ReservationService.retrying(() -> tx.execute(s -> {
            Entry e = own(spaceId, entryId, userId);
            if ("accepted".equals(e.status())) {
                return e;
            }
            Instant now = clock.instant();
            boolean offered = "offered".equals(e.status());
            if ("expired".equals(e.status()) || offered && !e.offerExpiresAt().isAfter(now)) {
                throw new BookingException(409, "waitlist_offer_expired", "La oferta venció.");
            }
            if (!offered) {
                throw new BookingException(409, "waitlist_not_offered", "Todavía no tienes una oferta para aceptar.");
            }
            if (e.eventId() == null) {
                UUID reservationId = reservations.bookOffered(spaceId, userId, e.startsAt(), e.endsAt(), now).reservationId();
                store.close(entryId, "accepted", reservationId, null);
            } else {
                store.close(entryId, "accepted", null, takeHeldSeat(e, now));
            }
            meters.counter("booking.waitlist.offers", "result", "accepted").increment();
            return store.find(spaceId, entryId, false).orElseThrow();
        }));
    }

    private UUID takeHeldSeat(Entry e, Instant now) {
        events.promoteHold(e.spaceId(), e.eventId());
        UUID id = UUID.randomUUID();
        if (!events.insertRegistration(id, e.eventId(), e.spaceId(), e.userId(), now)) {
            throw new BookingException(409, "already_registered", "Ya estás inscrito en este evento.");
        }
        EventRow event = events.find(e.spaceId(), e.eventId(), false).orElseThrow();
        publisher.publishEvent(new EventRegistrationChanged(UUID.randomUUID(), id, e.spaceId(), e.eventId(), e.userId(),
                EventRegistrationChanged.Change.PROMOTED_FROM_WAITLIST, event.title(), event.startsAt(), now));
        return id;
    }

    /** Sale de la lista; si tenía una oferta, lo ofrecido pasa al siguiente. */
    Entry leave(UUID spaceId, UUID entryId, UUID userId) {
        Entry left = tx.execute(s -> {
            Entry e = own(spaceId, entryId, userId);
            if (!"waiting".equals(e.status()) && !"offered".equals(e.status())) {
                throw new BookingException(409, "waitlist_closed", "Esa espera ya estaba cerrada.");
            }
            store.close(entryId, "left", null, null);
            if ("offered".equals(e.status())) {
                offers.release(e);
            }
            return store.find(spaceId, entryId, false).orElseThrow();
        });
        offers.offerQuietly(spaceId);
        return left;
    }

    private Entry own(UUID spaceId, UUID entryId, UUID userId) {
        return store.find(spaceId, entryId, true).filter(e -> e.userId().equals(userId))
                .orElseThrow(() -> new BookingException(404, null, null));
    }

    private static void requireEnabled(Policy policy) {
        if (!policy.waitlistEnabled()) {
            throw new BookingException(409, "waitlist_disabled", "Este espacio no tiene lista de espera.");
        }
    }

    private static BookingException started() {
        return new BookingException(409, "slot_started", "Ese horario ya empezó.");
    }
}
