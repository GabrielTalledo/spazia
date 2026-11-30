package pe.edu.pucp.tesis.spazia.alerting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** FE-100 y F-02: la regla decide la alarma local; abrir la alerta avisa al nodo, cerrarla limpia la pantalla y la reentrega no duplica. */
@SpringBootTest
class LocalAlarmListenerTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    LocalAlarmListener listener;

    private UUID rule(UUID space, String localAlarm) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO alert_rule (alert_rule_id, space_id, source, operator, hold_seconds, hysteresis, severity, enabled, local_alarm)
                VALUES (?, ?, 'node_silence', 'above', 0, 0, 'high', true, ?)
                """).param(id).param(space).param(localAlarm).update();
        return id;
    }

    private List<String> kinds(UUID alert) {
        return jdbc.sql("SELECT kind FROM command WHERE origin_kind = 'system' AND origin_id = ?").param(alert).query(String.class).list();
    }

    private List<String> awaitKinds(UUID alert, int expected) throws InterruptedException {
        Instant limit = Instant.now().plus(Duration.ofSeconds(10));
        while (kinds(alert).size() < expected && Instant.now().isBefore(limit)) {
            Thread.sleep(100);
        }
        return kinds(alert);
    }

    private AlertChanged change(UUID alert, UUID space, UUID rule, String change) {
        return new AlertChanged(alert, space, rule, change, "closed".equals(change) ? "closed" : "open", "high", Instant.now(), false);
    }

    @Test
    @DisplayName("FE-100: regla display_sound → aviso y sonido; cerrar → clear_display; la reentrega del evento no duplica órdenes")
    void displaySoundRuleWarnsThenClearsOnce() throws InterruptedException {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        fx.node(space);
        UUID rule = rule(space, "display_sound");
        UUID alert = UUID.randomUUID();

        tx.executeWithoutResult(s -> events.publishEvent(change(alert, space, rule, "opened")));
        assertThat(awaitKinds(alert, 2)).containsExactlyInAnyOrder("display_message", "play_sound");
        listener.on(change(alert, space, rule, "opened"));

        tx.executeWithoutResult(s -> events.publishEvent(change(alert, space, rule, "closed")));
        assertThat(awaitKinds(alert, 3)).containsExactlyInAnyOrder("display_message", "play_sound", "clear_display");
        listener.on(change(alert, space, rule, "closed"));
        assertThat(kinds(alert)).hasSize(3);
        assertThat(jdbc.sql("SELECT params->>'severity' FROM command WHERE origin_id = ? AND kind = 'display_message'").param(alert)
                .query(String.class).single()).isEqualTo("critical");
        assertThat(jdbc.sql("SELECT params->>'style' FROM command WHERE origin_id = ? AND kind = 'display_message'").param(alert)
                .query(String.class).single()).isEqualTo("alert");
    }

    @Test
    @DisplayName("FE-100: una regla sin alarma local (none) no emite ninguna orden al nodo")
    void noneRuleIssuesNothing() throws InterruptedException {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        fx.node(space);
        UUID rule = rule(space, "none");
        UUID alert = UUID.randomUUID();

        tx.executeWithoutResult(s -> events.publishEvent(change(alert, space, rule, "opened")));
        listener.on(change(alert, space, rule, "opened"));
        listener.on(change(alert, space, rule, "closed"));
        assertThat(kinds(alert)).isEmpty();
    }
}
