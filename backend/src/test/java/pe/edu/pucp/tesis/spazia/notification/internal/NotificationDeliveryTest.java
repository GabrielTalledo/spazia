package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.booking.ClosureScheduled;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;

/**
 * INV-10, CP-11, CP-37, DLT-015, FE-32: el aviso queda en la plataforma antes de cualquier canal; el correo respeta presupuesto,
 * consentimiento, silencio y un aviso por persona, canal y episodio. El reloj se controla pasando el instante a cada paso.
 */
@SpringBootTest
class NotificationDeliveryTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NotificationPlanner planner;

    @Autowired
    EmailDispatcher dispatcher;

    @Autowired
    NotificationChannel channel;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    PlatformTransactionManager transactions;

    NotificationFixture fx;
    InMemoryEmailChannel mail;

    @BeforeEach
    void setUp() {
        fx = new NotificationFixture(jdbc);
        fx.isolateQueue();
        mail = (InMemoryEmailChannel) channel;
        mail.down(false);
    }

    private static AlertChanged change(UUID alert, UUID space, UUID rule, String change, String severity, Instant at, boolean quiet) {
        return new AlertChanged(alert, space, rule, change, "open", severity, at, quiet);
    }

    @Test
    @DisplayName("INV-10 / CP-37: con el correo caído y el presupuesto agotado el aviso está en la plataforma; espera y vence a las 24 h")
    void platformFirstThenBudgetAndRetryWindow() {
        UUID space = fx.space();
        UUID a = fx.person("operator", space);
        UUID b = fx.person("operator", space);
        UUID c = fx.person("operator", space);
        Instant t0 = NotificationFixture.futureDay(10, 0);
        for (UUID p : List.of(a, b, c)) {
            fx.consent(p, true, t0.minusSeconds(60));
        }
        fx.recipientRule(space, "initial", "low", "operator", null, "email");
        UUID wired = fx.alert(space, "high", t0);
        new TransactionTemplate(transactions).executeWithoutResult(s -> events.publishEvent(
                change(wired, space, fx.ruleOf(wired), "opened", "high", t0, false)));
        await().atMost(Duration.ofSeconds(10)).until(() -> fx.count(wired, a, "platform") == 1 && fx.count(wired, c, "email") == 1);
        assertThat(fx.state(wired, a, "platform")).isEqualTo("sent");
        fx.isolateQueue();

        UUID alert = fx.alert(space, "medium", t0);
        planner.onAlert(change(alert, space, fx.ruleOf(alert), "opened", "medium", t0, false), t0);
        mail.down(true);
        EmailDispatcher.Pass down = dispatcher.dispatch(t0.plusSeconds(1), 2);
        assertThat(down.retried()).isEqualTo(2);
        assertThat(down.waitingBudget()).isEqualTo(1);
        assertThat(fx.count(alert, a, "platform") + fx.count(alert, b, "platform") + fx.count(alert, c, "platform")).isEqualTo(3);

        mail.down(false);
        EmailDispatcher.Pass sameDay = dispatcher.dispatch(t0.plus(Duration.ofMinutes(5)), 2);
        assertThat(sameDay.sent()).isZero();
        assertThat(sameDay.waitingBudget()).isEqualTo(2);

        Instant nextDay = t0.plus(Duration.ofHours(14));
        EmailDispatcher.Pass tomorrow = dispatcher.dispatch(nextDay, 2);
        assertThat(tomorrow.sent()).isEqualTo(2);
        assertThat(tomorrow.waitingBudget()).isEqualTo(1);

        EmailDispatcher.Pass late = dispatcher.dispatch(t0.plus(Duration.ofHours(25)), 2);
        assertThat(late.failed()).isEqualTo(1);
        assertThat(List.of(fx.state(alert, a, "email"), fx.state(alert, b, "email"), fx.state(alert, c, "email")))
                .containsExactlyInAnyOrder("sent", "sent", "failed");
        assertThat(fx.state(alert, c, "platform")).isEqualTo("sent");
    }

    @Test
    @DisplayName("CP-11: un aviso por persona, canal y episodio aunque escale; los correos de varios espacios salen en un solo mensaje")
    void oneNoticePerEpisodeAndDigestAcrossSpaces() {
        UUID s1 = fx.space();
        UUID s2 = fx.space();
        UUID op = fx.person("operator", s1, s2);
        UUID boss = fx.person("operator", s1);
        UUID guest = fx.person("operator");
        Instant t0 = NotificationFixture.futureDay(11, 0);
        fx.consent(op, true, t0.minusSeconds(60));
        fx.consent(boss, true, t0.minusSeconds(60));
        fx.recipientRule(s1, "initial", "medium", "operator", null, "email");
        fx.recipientRule(s1, "initial", "low", "operator", op, "email");
        fx.recipientRule(s1, "escalation", "low", "operator", null, "email");
        fx.recipientRule(s2, "initial", "low", "operator", null, "email");
        UUID a1 = fx.alert(s1, "medium", t0);
        UUID a2 = fx.alert(s2, "low", t0);

        planner.onAlert(change(a1, s1, fx.ruleOf(a1), "opened", "medium", t0, false), t0);
        planner.onAlert(change(a2, s2, fx.ruleOf(a2), "opened", "low", t0, false), t0);
        planner.onAlert(change(a1, s1, fx.ruleOf(a1), "escalated", "medium", t0.plus(Duration.ofMinutes(30)), false),
                t0.plus(Duration.ofMinutes(30)));

        assertThat(fx.count(a1, op, "platform")).isEqualTo(1);
        assertThat(fx.count(a1, op, "email")).isEqualTo(1);
        assertThat(fx.count(a1, boss, "email")).isEqualTo(1);
        assertThat(fx.count(a1, guest, "platform")).isZero();

        int before = mail.sent().size();
        EmailDispatcher.Pass pass = dispatcher.dispatch(t0.plus(Duration.ofMinutes(31)), 80);
        assertThat(pass.sent()).isEqualTo(3);
        assertThat(mail.sent().size() - before).isEqualTo(2);
        long digests = jdbc.sql("SELECT count(DISTINCT digest_id) FROM notification WHERE recipient_id = ? AND channel = 'email'").param(op)
                .query(Long.class).single();
        assertThat(digests).isEqualTo(1);
    }

    @Test
    @DisplayName("DLT-015: en el silencio la severidad media espera a las 07:00 y la alta sale; sin consentimiento solo plataforma")
    void quietHoursDeferMediumButNotHigh() {
        UUID space = fx.space();
        UUID op = fx.person("operator", space);
        UUID noConsent = fx.person("operator", space);
        Instant night = NotificationFixture.futureDay(23, 30);
        fx.consent(op, true, night.minusSeconds(60));
        fx.consent(noConsent, true, night.minusSeconds(120));
        fx.consent(noConsent, false, night.minusSeconds(60));
        fx.recipientRule(space, "initial", "low", "operator", null, "email");
        UUID medium = fx.alert(space, "medium", night);
        UUID high = fx.alert(space, "high", night);

        planner.onAlert(change(medium, space, fx.ruleOf(medium), "opened", "medium", night, true), night);
        planner.onAlert(change(high, space, fx.ruleOf(high), "opened", "high", night, false), night);

        Instant seven = night.atZone(NotificationFixture.LIMA).plusDays(1).withHour(7).withMinute(0).toInstant();
        assertThat(fx.nextAttempt(medium, op)).isEqualTo(seven);
        assertThat(fx.nextAttempt(high, op)).isEqualTo(night);
        assertThat(fx.count(medium, noConsent, "platform")).isEqualTo(1);
        assertThat(fx.count(medium, noConsent, "email")).isZero();
    }

    @Test
    @DisplayName("FE-32 / NE-03: un cierre con aviso llega una vez a cada afectado; el correo solo si lo prefiere y consintió")
    void closureReachesEachAffectedOnce() {
        UUID space = fx.space();
        UUID holder = fx.person("user");
        UUID mailer = fx.person("user");
        Instant t0 = NotificationFixture.futureDay(9, 0);
        fx.consent(mailer, true, t0.minusSeconds(60));
        jdbc.sql("INSERT INTO channel_preference (app_user_id, preferred_channel) VALUES (?, 'email')").param(mailer).update();
        List<UUID> reservations = List.of(reservation(space, holder, t0, 1), reservation(space, holder, t0, 2),
                reservation(space, mailer, t0, 3));
        UUID closure = UUID.randomUUID();
        ClosureScheduled e = new ClosureScheduled(closure, space, t0.plus(Duration.ofDays(1)), t0.plus(Duration.ofDays(2)), "maintenance",
                true, reservations);

        planner.onClosure(e, t0);
        planner.onClosure(e, t0);

        assertThat(fx.count(closure, holder, "platform")).isEqualTo(1);
        assertThat(fx.count(closure, holder, "email")).isZero();
        assertThat(fx.count(closure, mailer, "platform")).isEqualTo(1);
        assertThat(fx.count(closure, mailer, "email")).isEqualTo(1);
    }

    private UUID reservation(UUID space, UUID person, Instant base, int hour) {
        UUID slot = UUID.randomUUID();
        Instant start = base.plus(Duration.ofDays(1)).plus(Duration.ofHours(hour));
        jdbc.sql("""
                INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status)
                VALUES (?, ?, tstzrange(?, ?), 'reservation', 'released')
                """).param(slot).param(space).param(NotificationStore.utc(start)).param(NotificationStore.utc(start.plusSeconds(3600)))
                .update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, party_size,
                                         released_at, release_reason)
                VALUES (?, ?, ?, ?, 'released', ?, ?, 1, ?, 'closure')
                """).param(id).param(space).param(slot).param(person).param(NotificationStore.utc(start))
                .param(NotificationStore.utc(start.plusSeconds(3600))).param(NotificationStore.utc(start)).update();
        return id;
    }

    @Test
    @DisplayName("SR-05 / RS-04: si la persona retira el consentimiento tras planificar, el correo pendiente no sale y queda fallido")
    void withdrawnConsentStopsPendingEmail() {
        UUID space = fx.space();
        UUID op = fx.person("operator", space);
        Instant t0 = NotificationFixture.futureDay(10, 0);
        fx.consent(op, true, t0.minusSeconds(120));
        fx.recipientRule(space, "initial", "low", "operator", null, "email");
        UUID alert = fx.alert(space, "high", t0);
        planner.onAlert(change(alert, space, fx.ruleOf(alert), "opened", "high", t0, false), t0);
        assertThat(fx.state(alert, op, "email")).isEqualTo("pending");
        fx.consent(op, false, t0.minusSeconds(30));
        int before = mail.sent().size();
        dispatcher.dispatch(t0.plusSeconds(1), 10);
        assertThat(mail.sent().size()).isEqualTo(before);
        assertThat(fx.state(alert, op, "email")).isEqualTo("failed");
        assertThat(fx.state(alert, op, "platform")).isEqualTo("sent");
    }
}
