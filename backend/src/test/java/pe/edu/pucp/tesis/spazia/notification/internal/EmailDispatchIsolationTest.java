package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import pe.edu.pucp.tesis.spazia.notification.internal.email.ClasspathEmailComposer;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;
import tools.jackson.databind.json.JsonMapper;

/** Un lote que no se puede armar (compositor o clave de SSM) no aborta la pasada ni gasta cupo ni intento (D-17, ADR-0016). */
@SpringBootTest
class EmailDispatchIsolationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NotificationPlanner planner;

    @Autowired
    NotificationStore store;

    @Autowired
    RecipientQueries recipients;

    @Autowired
    NotificationChannel channel;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    EmailPreferences preferences;

    @Autowired
    ObjectProvider<FeatureSwitches> switches;

    @Autowired
    ClasspathEmailComposer composer;

    @Autowired
    UnsubscribeTokens tokens;

    @Autowired
    JsonMapper json;

    @Test
    @DisplayName("D-17: si falla el armado del correo de una persona, su lote vuelve a la cola sin consumir cupo y los demás salen")
    void composeFailureIsIsolated() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        fx.isolateQueue();
        ((InMemoryEmailChannel) channel).down(false);
        UUID space = fx.space();
        UUID broken = fx.person("operator", space);
        UUID fine = fx.person("operator", space);
        Instant t0 = NotificationFixture.futureDay(10, 0);
        fx.consent(broken, true, t0.minusSeconds(60));
        fx.consent(fine, true, t0.minusSeconds(60));
        fx.recipientRule(space, "initial", "low", "operator", null, "email");
        UUID alert = fx.alert(space, "medium", t0);
        planner.onAlert(new AlertChanged(alert, space, fx.ruleOf(alert), "opened", "open", "medium", t0, false), t0);

        EmailEnvelopes failing = new EmailEnvelopes(composer, tokens, json, "http://localhost:5173") {
            @Override
            NotificationChannel.Envelope envelope(String to, UUID recipient, List<NotificationStore.Due> items, Instant now) {
                if (recipient.equals(broken)) {
                    throw new IllegalStateException("AccessDenied al leer la clave");
                }
                return super.envelope(to, recipient, items, now);
            }
        };
        EmailDispatcher dispatcher = new EmailDispatcher(store, recipients, channel, transactions, Clock.system(ZoneId.of("UTC")), 80,
                24, 3, preferences, failing, switches);

        EmailDispatcher.Pass pass = dispatcher.dispatch(t0.plusSeconds(1), 80);

        assertThat(pass.sent()).isEqualTo(1);
        assertThat(pass.retried()).isEqualTo(1);
        assertThat(fx.state(alert, fine, "email")).isEqualTo("sent");
        assertThat(fx.state(alert, broken, "email")).isEqualTo("pending");
        assertThat(jdbc.sql("SELECT attempts FROM notification WHERE source_id = ? AND recipient_id = ? AND channel = 'email'")
                .param(alert).param(broken).query(Integer.class).single()).isZero();
        assertThat(store.budget(t0.atZone(ZoneId.of("America/Lima")).toLocalDate(), 80)[1]).isEqualTo(1);
    }
}
