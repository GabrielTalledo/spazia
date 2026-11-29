package pe.edu.pucp.tesis.spazia.booking.internal.noshow;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.BookingFixture;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.ReservationRow;
import pe.edu.pucp.tesis.spazia.booking.internal.OccupancyCaptures;
import pe.edu.pucp.tesis.spazia.booking.internal.ReservationService;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;

/**
 * FE-06 (SPEC-025 R14–R16, RS-08, INV-03): con check-in obligatorio y margen vencido la reserva se libera ({@code no_show}), la
 * franja se ofrece a la lista de espera y la persona conserva sus cuotas sin sanción; sin medición ni check-in obligatorio no se libera.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
class NoShowReleaseTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BookingStore store;

    @Autowired
    OccupancyCaptures occupancy;

    @Autowired
    ReservationService reservations;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    AuditTrail audit;

    @Autowired
    MeterRegistry meters;

    private ReservationRow book(UUID space, UUID user, Instant from) {
        return tx.execute(s -> reservations.book(space, user, from, from.plusSeconds(3600), 1, null, Instant.now()));
    }

    private String status(ReservationRow r) {
        return jdbc.sql("SELECT status FROM reservation WHERE reservation_id = ?").param(r.reservationId()).query(String.class).single();
    }

    @Test
    @DisplayName("R14–R16: sin check-in pasado el margen se libera y se ofrece sin tocar cuotas ni sancionar; R15: sin medición no se libera")
    void releasesWithoutPenaltyAndOffersTheSlot() {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID strict = fx.space(30);
        fx.policy(strict, true, true, 1, 1);
        UUID lenient = fx.space(30);
        fx.policy(lenient, true, false, 1, 1);
        UUID ana = fx.person("user");
        UUID luis = fx.person("user");
        UUID waiting = fx.person("user");
        Instant from = BookingFixture.at(2, 10);
        ReservationRow missed = book(strict, ana, from);
        ReservationRow unmeasured = book(lenient, luis, from);
        UUID entry = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO waitlist_entry (waitlist_entry_id, space_id, app_user_id, slot, status, created_at)
                VALUES (?, ?, ?, tstzrange(CAST(? AS timestamptz), CAST(? AS timestamptz), '[)'), 'waiting', now())
                """).param(entry).param(strict).param(waiting).param(BookingFixture.utc(from))
                .param(BookingFixture.utc(from.plusSeconds(3600))).update();
        Clock clock = Clock.fixed(from.plus(Duration.ofMinutes(16)), ZoneOffset.UTC);
        NoShowRelease task = new NoShowRelease(jdbc, store, occupancy, tx, publisher, audit, meters, clock);

        task.run(new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), clock.instant(), 1, ZoneId.of("America/Lima"),
                Map.of()));

        assertThat(status(missed)).isEqualTo("released");
        assertThat(jdbc.sql("SELECT release_reason FROM reservation WHERE reservation_id = ? AND released_at IS NOT NULL")
                .param(missed.reservationId()).query(String.class).single()).isEqualTo("no_show");
        assertThat(jdbc.sql("SELECT status FROM calendar_slot WHERE calendar_slot_id = ?").param(missed.slotId()).query(String.class)
                .single()).isEqualTo("released");
        assertThat(jdbc.sql("SELECT status FROM waitlist_entry WHERE waitlist_entry_id = ?").param(entry).query(String.class).single())
                .isEqualTo("offered");
        assertThat(status(unmeasured)).isEqualTo("confirmed");

        ReservationRow again = book(strict, ana, from.plus(Duration.ofHours(3)));
        assertThat(again.status()).isEqualTo("confirmed");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM information_schema.tables
                 WHERE table_schema = current_schema() AND (table_name LIKE '%sanction%' OR table_name LIKE '%penalt%')
                """).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("DPR-091: una reserva creada con la franja empezada no se libera antes de su margen, contado desde su creación")
    void lateReservationKeepsItsOwnMargin() {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        fx.policy(space, true, true, 1, 1);
        Instant from = BookingFixture.at(2, 10);
        ReservationRow late = book(space, fx.person("user"), from);
        Instant createdAt = from.plus(Duration.ofMinutes(10));
        jdbc.sql("UPDATE reservation SET created_at = CAST(? AS timestamptz) WHERE reservation_id = ?")
                .param(BookingFixture.utc(createdAt)).param(late.reservationId()).update();

        runAt(from.plus(Duration.ofMinutes(16)));
        assertThat(status(late)).isEqualTo("confirmed");

        runAt(createdAt.plus(Duration.ofMinutes(15)));
        assertThat(status(late)).isEqualTo("released");
    }

    private void runAt(Instant at) {
        Clock clock = Clock.fixed(at, ZoneOffset.UTC);
        new NoShowRelease(jdbc, store, occupancy, tx, publisher, audit, meters, clock).run(new TaskContext(UUID.randomUUID(),
                UUID.randomUUID(), Optional.empty(), at, 1, ZoneId.of("America/Lima"), Map.of()));
    }
}
