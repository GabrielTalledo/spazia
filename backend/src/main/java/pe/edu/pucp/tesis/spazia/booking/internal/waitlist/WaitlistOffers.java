package pe.edu.pucp.tesis.spazia.booking.internal.waitlist;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.WaitlistOfferIssued;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.Policy;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore;
import pe.edu.pucp.tesis.spazia.booking.internal.waitlist.WaitlistStore.Entry;

/**
 * Emisión y vencimiento de ofertas (R9–R11, R13; DPR-084). Se emiten con el candado de ofertas del espacio en exclusiva, de modo
 * que ninguna reserva se cuele entre comprobar que la franja está libre y ofrecerla; una oferta de evento retiene su asiento.
 */
@Component
class WaitlistOffers {

    private static final Logger LOG = LoggerFactory.getLogger(WaitlistOffers.class);

    private final WaitlistStore store;
    private final BookingStore bookings;
    private final EventStore events;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher publisher;
    private final MeterRegistry meters;
    private final Clock clock;

    WaitlistOffers(WaitlistStore store, BookingStore bookings, EventStore events, TransactionTemplate tx,
                   ApplicationEventPublisher publisher, MeterRegistry meters, Clock clock) {
        this.store = store;
        this.bookings = bookings;
        this.events = events;
        // Transacción propia: se llama también después del commit que liberó la franja.
        this.tx = new TransactionTemplate(tx.getTransactionManager());
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.publisher = publisher;
        this.meters = meters;
        this.clock = clock;
    }

    /** Vence las ofertas pasadas y ofrece todo lo libre en los espacios con gente esperando (tarea {@code waitlist_offers}). */
    void sweep() {
        Instant now = clock.instant();
        int expired = ReservationService.retrying(() -> tx.execute(s -> {
            var due = store.dueOffers(now);
            due.forEach(e -> {
                store.close(e.entryId(), "expired", null, null);
                release(e);
            });
            store.expireStale(now);
            return due.size();
        }));
        meters.counter("booking.waitlist.offers", "result", "expired").increment(expired);
        store.spacesWaiting().forEach(this::offer);
    }

    /** Devuelve el asiento que retenía una oferta de evento. */
    void release(Entry e) {
        if (e.eventId() != null) {
            events.dropHold(e.spaceId(), e.eventId());
        }
    }

    /** Ofrece lo libre del espacio a quienes esperan, en orden de llegada. */
    void offer(UUID spaceId) {
        ReservationService.retrying(() -> tx.execute(s -> {
            bookings.lockOffers(spaceId, true);
            Policy policy = bookings.policy(spaceId);
            if (policy.waitlistEnabled()) {
                Instant now = clock.instant();
                Duration window = Duration.ofMinutes(policy.waitlistOfferMinutes());
                for (Entry e : store.waiting(spaceId)) {
                    Optional<Instant> expiry = e.eventId() == null ? slotExpiry(e, now, window) : seatExpiry(e, now, window);
                    expiry.ifPresent(until -> issue(e, now, until));
                }
            }
            return null;
        }));
    }

    /** Intento inmediato tras una liberación; si falla, la tarea periódica lo repite. */
    void offerQuietly(UUID spaceId) {
        try {
            offer(spaceId);
        } catch (RuntimeException e) {
            LOG.warn("No se pudo ofrecer lo liberado en el espacio {}; lo hará la tarea periódica", spaceId, e);
        }
    }

    private void issue(Entry e, Instant now, Instant until) {
        store.offer(e.entryId(), now, until);
        publisher.publishEvent(new WaitlistOfferIssued(UUID.randomUUID(), e.entryId(), e.spaceId(), e.userId(), e.eventId(),
                e.startsAt(), e.endsAt(), until, now));
    }

    /** Vence al empezar la franja; si ya empezó y la liberó una ausencia, al terminar (DPR-084). */
    private Optional<Instant> slotExpiry(Entry e, Instant now, Duration window) {
        boolean started = !e.startsAt().isAfter(now);
        if (started && (!e.endsAt().isAfter(now) || !store.releasedByNoShow(e.spaceId(), e.startsAt(), e.endsAt()))) {
            return Optional.empty();
        }
        if (store.occupied(e.spaceId(), e.startsAt(), e.endsAt()) || store.offered(e.spaceId(), e.startsAt(), e.endsAt())) {
            return Optional.empty();
        }
        return Optional.of(earliest(now.plus(window), started ? e.endsAt() : e.startsAt()));
    }

    /** Retiene un asiento del evento aún no empezado; la oferta vence a más tardar al empezar. */
    private Optional<Instant> seatExpiry(Entry e, Instant now, Duration window) {
        return events.find(e.spaceId(), e.eventId(), false)
                .filter(v -> "active".equals(v.slotStatus()) && v.registrationOpen() && v.startsAt().isAfter(now))
                .filter(v -> events.holdSeat(e.spaceId(), e.eventId()))
                .map(v -> earliest(now.plus(window), v.startsAt()));
    }

    private static Instant earliest(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
