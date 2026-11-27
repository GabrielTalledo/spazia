package pe.edu.pucp.tesis.spazia.identity.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture.Person;
import pe.edu.pucp.tesis.spazia.identity.internal.privacy.PrivacyService;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** CP-29, FE-94, RS-04: exportar mis datos incluye lo guardado y borrar deja cero filas personales según el inventario de 03 §8. */
@SpringBootTest
@AutoConfigureMockMvc
class PrivacyArcoTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    PrivacyService privacy;

    @Test
    @DisplayName("CP-29: el archivo exportado trae mis datos y, al borrar, ninguna tabla conserva filas mías y la cuenta queda anonimizada")
    void exportThenEraseLeavesNoPersonalRows() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        Person me = SessionFixture.create(jdbc, "operator", space);
        jdbc.sql("INSERT INTO user_preference (app_user_id, prefs, version) VALUES (?, '{}'::jsonb, 1)").param(me.id()).update();
        jdbc.sql("INSERT INTO channel_preference (app_user_id, preferred_channel) VALUES (?, 'platform')").param(me.id()).update();
        jdbc.sql("INSERT INTO notification_consent (notification_consent_id, app_user_id, channel, granted, notice_version) "
                + "VALUES (gen_random_uuid(), ?, 'email', true, 'v1')").param(me.id()).update();
        jdbc.sql("""
                INSERT INTO notification (notification_id, space_id, source_kind, source_id, recipient_id, stage, channel, state,
                                          next_attempt_at, template_code, payload)
                VALUES (gen_random_uuid(), ?, 'system', gen_random_uuid(), ?, 'initial', 'platform', 'sent', now(), 't', '{}'::jsonb)
                """).param(space).param(me.id()).update();
        UUID conversation = UUID.randomUUID();
        jdbc.sql("INSERT INTO ai_conversation (ai_conversation_id, app_user_id, space_id, title, expires_at) "
                + "VALUES (?, ?, ?, 'Consulta', now() + interval '1 day')").param(conversation).param(me.id()).param(space).update();
        jdbc.sql("INSERT INTO ai_message (ai_message_id, ai_conversation_id, role, content) VALUES (gen_random_uuid(), ?, 'user', 'hola')")
                .param(conversation).update();
        jdbc.sql("INSERT INTO ai_call (ai_call_id, app_user_id, space_id, ts, status, model, reserved_cost_usd, result_id) "
                + "VALUES (gen_random_uuid(), ?, ?, now(), 'succeeded', 'm', 0.001, gen_random_uuid())")
                .param(me.id()).param(space).update();

        var file = mvc.perform(get("/api/v1/me/data-export?download=true").cookie(new Cookie("__Host-session", me.token()))).andReturn().getResponse();
        assertThat(file.getStatus()).isEqualTo(200);
        assertThat(file.getHeader("Content-Disposition")).contains("mis-datos.json");
        assertThat(file.getContentAsString()).contains("Persona de prueba", "Consulta", "hola");
        assertThat(privacy.verify(me.id())).isNotEmpty();

        var res = mvc.perform(delete("/api/v1/me").cookie(new Cookie("__Host-session", me.token()))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(204);

        assertThat(privacy.verify(me.id())).isEmpty();
        assertThat(jdbc.sql("SELECT email FROM app_user WHERE app_user_id = ?").param(me.id()).query(String.class).single())
                .startsWith("anonimo-");
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE actor_id = ? AND action = 'identity.account.anonymized'")
                .param(me.id()).query(Integer.class).single()).isEqualTo(1);
    }
}
