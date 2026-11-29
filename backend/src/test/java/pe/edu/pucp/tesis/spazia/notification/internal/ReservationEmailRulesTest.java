package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.booking.ClosureScheduled;
import pe.edu.pucp.tesis.spazia.booking.ReservationChanged;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;

/** Correo de cancelación por cierre y reglas del recordatorio: plataforma, presupuesto y reprogramación (SPEC-021 R9 a R12). */
@SpringBootTest
class ReservationEmailRulesTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NotificationPlanner planner;

    @Autowired
    ReminderDispatcher reminders;

    @Autowired
    ReservationNotifications reservations;

    @Test
    @DisplayName("R9 y R12: la cancelación por cierre envía correo con el consentimiento, aunque el canal preferido sea la plataforma")
    void closureEmailOnlyNeedsConsent() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID person = fx.person("user");
        Instant now = NotificationFixture.futureDay(9, 0);
        fx.consent(person, true, now.minusSeconds(60));
        UUID reservation = reservation(space, person, now.plus(Duration.ofDays(1)), "released");
        UUID closure = UUID.randomUUID();

        planner.onClosure(new ClosureScheduled(closure, space, now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(2)),
                "maintenance", true, List.of(reservation)), now);

        assertThat(fx.count(closure, person, "email")).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-10: sin consentimiento de correo el recordatorio llega igual a la plataforma")
    void reminderReachesPlatformWithoutConsent() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID person = fx.person("user");
        Instant start = NotificationFixture.futureDay(12, 0);
        UUID id = reservation(space, person, start, "confirmed");
        Instant due = start.minus(Duration.ofHours(2));
        reminder(id, person, space, start, due, "scheduled");

        reminders.dispatch(due.plusSeconds(1));

        assertThat(state(id)).isEqualTo("sent");
        assertThat(fx.count(id, person, "platform")).isEqualTo(1);
        assertThat(fx.count(id, person, "email")).isZero();
    }

    @Test
    @DisplayName("R10: el corte del 80 % cuenta los correos que la misma pasada ya encoló")
    void budgetCountsTheCurrentPass() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        jdbc.sql("UPDATE reservation_reminder SET state = 'skipped_cancelled' WHERE state = 'scheduled'").update();
        Instant start = NotificationFixture.futureDay(12, 0);
        Instant due = start.minus(Duration.ofHours(2));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            UUID person = fx.person("user");
            fx.consent(person, true, Instant.now().minusSeconds(60));
            Instant slot = start.plus(Duration.ofHours(i * 2L));
            UUID id = reservation(space, person, slot, "confirmed");
            reminder(id, person, space, slot, due.plusSeconds(i), "scheduled");
            first = i == 0 ? id : first;
            second = i == 1 ? id : second;
        }
        jdbc.sql("INSERT INTO notification_email_budget (day, daily_limit, used) VALUES (?, 80, 64) "
                        + "ON CONFLICT (day) DO UPDATE SET daily_limit = 80, used = 64")
                .param(due.atZone(EmailDates.LIMA).toLocalDate()).update();

        reminders.dispatch(due.plusSeconds(5));

        assertThat(List.of(state(first), state(second))).containsExactly("sent", "skipped_budget");
    }

    @Test
    @DisplayName("R10: un recordatorio omitido se vuelve a programar cuando la reserva cambia de hora")
    void skippedReminderIsRecreated() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID person = fx.person("user");
        Instant start = NotificationFixture.futureDay(12, 0);
        UUID id = reservation(space, person, start, "confirmed");
        reminder(id, person, space, start, null, "skipped_late");
        Instant moved = start.plus(Duration.ofDays(3));

        reservations.onChanged(new ReservationChanged(UUID.randomUUID(), id, space, person, start, start.plusSeconds(3600), moved,
                moved.plusSeconds(3600), 2, Instant.now()));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(state(id)).isEqualTo("scheduled"));
    }

    private String state(UUID reservation) {
        return jdbc.sql("SELECT state FROM reservation_reminder WHERE reservation_id = ?").param(reservation).query(String.class)
                .single();
    }

    private void reminder(UUID id, UUID person, UUID space, Instant start, Instant due, String state) {
        jdbc.sql("INSERT INTO reservation_reminder (reservation_id, app_user_id, space_id, starts_at, due_at, state, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, now())")
                .param(id).param(person).param(space).param(NotificationStore.utc(start))
                .param(due == null ? null : NotificationStore.utc(due)).param(state).update();
    }

    private UUID reservation(UUID space, UUID person, Instant start, String status) {
        UUID slot = UUID.randomUUID();
        jdbc.sql("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) "
                        + "VALUES (?, ?, tstzrange(?, ?), 'reservation', ?)")
                .param(slot).param(space).param(NotificationStore.utc(start)).param(NotificationStore.utc(start.plusSeconds(3600)))
                .param("confirmed".equals(status) ? "active" : "released").update();
        UUID id = UUID.randomUUID();
        boolean released = "released".equals(status);
        jdbc.sql("INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, "
                        + "party_size, released_at, release_reason) VALUES (?, ?, ?, ?, ?, ?, ?, 2, ?, ?)")
                .param(id).param(space).param(slot).param(person).param(status).param(NotificationStore.utc(start))
                .param(NotificationStore.utc(start.plusSeconds(3600))).param(released ? NotificationStore.utc(start) : null)
                .param(released ? "closure" : null).update();
        return id;
    }
}
