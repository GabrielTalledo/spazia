package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.notification.internal.email.ClasspathEmailComposer;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import tools.jackson.databind.json.JsonMapper;

/** CAMBIO-011: el correo de una alerta enlaza a su detalle en la consola de operación con el espacio, no a la bandeja. */
@SpringBootTest
class AlertEmailLinkTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NotificationPlanner planner;

    @Autowired
    JsonMapper json;

    @Test
    @DisplayName("CAMBIO-011: el aviso de alerta lleva /ops/alerts?space=&alert= y el correo lo usa como enlace")
    void alertEmailLinksToOpsAlert() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        fx.isolateQueue();
        UUID space = fx.space();
        UUID person = fx.person("operator", space);
        Instant t0 = NotificationFixture.futureDay(10, 0);
        fx.consent(person, true, t0.minusSeconds(60));
        fx.recipientRule(space, "initial", "low", "operator", null, "email");
        UUID alert = fx.alert(space, "medium", t0);
        jdbc.sql("UPDATE alert_rule SET response_steps = ?, consequence = ? WHERE alert_rule_id = ?")
                .param("Revisar <el> equipo\nAvisar al encargado").param("El espacio queda sin datos").param(fx.ruleOf(alert)).update();
        planner.onAlert(new AlertChanged(alert, space, fx.ruleOf(alert), "opened", "open", "medium", t0, false), t0);

        String payload = jdbc.sql("SELECT payload::text FROM notification WHERE source_id = ? AND recipient_id = ? AND channel = 'email'")
                .param(alert).param(person).query(String.class).single();
        @SuppressWarnings("unchecked")
        Map<String, Object> model = json.readValue(payload, Map.class);
        String expected = "/ops/alerts?space=" + space + "&alert=" + alert;
        assertThat(model.get("path")).isEqualTo(expected);

        var mail = new ClasspathEmailComposer("https://app.example.test").compose(EmailKind.ALERT, "alert_raised",
                java.util.Locale.forLanguageTag("es-PE"), model, Optional.empty());
        assertThat(mail.text()).contains("https://app.example.test" + expected);
        // CAMBIO-019: el correo lleva el procedimiento de la regla, escapado en HTML y con un paso por línea.
        assertThat(mail.html()).contains("Qué hacer").contains("1. Revisar &lt;el&gt; equipo<br>2. Avisar al encargado")
                .contains("El espacio queda sin datos").doesNotContain("<el>");
        assertThat(mail.text()).contains("Qué hacer:\n1. Revisar <el> equipo\n2. Avisar al encargado");
    }
}
