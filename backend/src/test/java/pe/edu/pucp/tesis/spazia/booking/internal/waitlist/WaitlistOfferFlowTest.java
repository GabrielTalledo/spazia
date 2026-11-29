package pe.edu.pucp.tesis.spazia.booking.internal.waitlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.BookingFixture;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore;
import pe.edu.pucp.tesis.spazia.booking.internal.waitlist.WaitlistStore.Entry;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * FE-05 (SPEC-025 R8–R12, INV-04) con reloj fijo: al liberarse la franja se ofrece al primero; vencida la oferta pasa al segundo; un
 * tercero no reserva sobre la oferta y dos aceptaciones simultáneas producen una sola reserva.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
class WaitlistOfferFlowTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    WaitlistStore store;

    @Autowired
    BookingStore bookings;

    @Autowired
    EventStore events;

    @Autowired
    ReservationService reservations;

    @Autowired
    SpaceDirectory spaces;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    MeterRegistry meters;

    /** Servicios de la lista de espera vistos en un instante dado; no guardan estado propio, todo vive en la base. */
    private record Waitlist(Instant now, WaitlistOffers offers, WaitlistService service) {
    }

    private Waitlist at(Instant now) {
        Clock fixed = Clock.fixed(now, ZoneOffset.UTC);
        WaitlistOffers offers = new WaitlistOffers(store, bookings, events, tx, publisher, meters, fixed);
        return new Waitlist(now, offers,
                new WaitlistService(store, offers, bookings, events, reservations, spaces, tx, publisher, meters, fixed));
    }

    private String status(UUID entry) {
        return jdbc.sql("SELECT status FROM waitlist_entry WHERE waitlist_entry_id = ?").param(entry).query(String.class).single();
    }

    @Test
    @DisplayName("R9–R12: la oferta va al primero, vence y pasa al segundo; R11 bloquea a terceros; dos aceptaciones dan una reserva")
    void offerExpiresToTheNextAndConcurrentAcceptsBookOnce() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, true, false, 3, 1);
        UUID holder = fx.person("user");
        UUID first = fx.person("user");
        UUID second = fx.person("user");
        UUID third = fx.person("user");
        Instant from = BookingFixture.at(2, 10);
        Instant to = from.plusSeconds(3600);
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Waitlist start = at(t0);

        ReservationRow taken = tx.execute(st -> reservations.book(space, holder, from, to, 1, null, start.now()));
        Entry a = start.service().joinSlot(space, first, from, to);
        Waitlist later = at(t0.plusSeconds(1));
        Entry b = later.service().joinSlot(space, second, from, to);
        tx.executeWithoutResult(st -> {
            bookings.markCancelled(taken.reservationId(), later.now());
            bookings.setSlotStatus(space, taken.slotId(), "cancelled");
        });

        later.offers().offer(space);
        assertThat(status(a.entryId())).isEqualTo("offered");
        assertThat(status(b.entryId())).isEqualTo("waiting");
        assertThat(store.find(space, a.entryId(), false).orElseThrow().offerExpiresAt())
                .isEqualTo(later.now().plus(Duration.ofMinutes(30)));
        assertThatThrownBy(() -> tx.execute(st -> reservations.book(space, third, from, to, 1, null, later.now())))
                .isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo("waitlist_offer_pending"));

        Waitlist expired = at(later.now().plus(Duration.ofMinutes(31)));
        expired.offers().sweep();
        assertThat(status(a.entryId())).isEqualTo("expired");
        assertThat(status(b.entryId())).isEqualTo("offered");
        WaitlistService service = expired.service();
        assertThatThrownBy(() -> service.accept(space, a.entryId(), first))
                .isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo("waitlist_offer_expired"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Entry>> calls = List.of(pool.submit(() -> {
                go.await();
                return service.accept(space, b.entryId(), second);
            }), pool.submit(() -> {
                go.await();
                return service.accept(space, b.entryId(), second);
            }));
            go.countDown();
            UUID one = calls.get(0).get().reservationId();
            UUID other = calls.get(1).get().reservationId();
            assertThat(one).isNotNull().isEqualTo(other);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM reservation WHERE space_id = ? AND app_user_id = ? AND status = 'confirmed'")
                .param(space).param(second).query(Integer.class).single()).isEqualTo(1);
        assertThat(status(b.entryId())).isEqualTo("accepted");
    }
}
