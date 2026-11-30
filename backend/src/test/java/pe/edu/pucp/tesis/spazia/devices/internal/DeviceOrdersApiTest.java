package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F3-05: reenvío con el mismo command_id (INV-08), vencimiento, auditoría inalterable, mensajes de pantalla y alta guiada. */
@SpringBootTest
@AutoConfigureMockMvc
class DeviceOrdersApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    CommandService commands;

    @Autowired
    LinkService link;

    JsonMapper json = JsonMapper.builder().build();

    private String admin() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }

    private JsonNode send(String token, boolean post, String url, String body, int expected) throws Exception {
        var b = post ? post(url) : get(url);
        b.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        if (body != null) {
            b.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(url + " " + res.getContentAsString()).isEqualTo(expected);
        return res.getContentAsString().isBlank() ? null : json.readTree(res.getContentAsString());
    }

    @Test
    @DisplayName("INV-08: el reenvío conserva command_id, tras 3 responde 409, la vencida pasa a expired y queda auditoría inalterable")
    void resendKeepsCommandIdThenConflictsAndAuditIsAppendOnly() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        String admin = admin();
        String order = "{\"type\":\"display_message\",\"params\":{\"text\":\"Hola\",\"severity\":\"info\",\"ttl_s\":30}}";
        String commandId = send(admin, true, "/api/v1/nodes/" + node + "/commands", order, 202).path("command_id").asString();
        String resend = "/api/v1/nodes/" + node + "/commands/" + commandId + "/resend";
        for (int i = 1; i <= 3; i++) {
            JsonNode again = send(admin, true, resend, null, 202);
            assertThat(again.path("command_id").asString()).isEqualTo(commandId);
        }
        send(admin, true, resend, null, 409);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_id = ?::uuid AND action IN ('command.issue', 'command.resend')")
                .param(commandId).query(Long.class).single()).isEqualTo(4L);
        assertThatThrownBy(() -> jdbc.sql("UPDATE audit_log SET action = 'x' WHERE entity_id = ?::uuid").param(commandId).update())
                .hasMessageContaining("audit_log");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_log WHERE entity_id = ?::uuid").param(commandId).update())
                .hasMessageContaining("audit_log");

        String second = send(admin, true, "/api/v1/nodes/" + node + "/commands", order, 202).path("command_id").asString();
        jdbc.sql("UPDATE command SET expires_at = now() - interval '1 second' WHERE command_id = ?::uuid").param(second).update();
        commands.expireDue();
        assertThat(jdbc.sql("SELECT state FROM command WHERE command_id = ?::uuid").param(second).query(String.class).single())
                .isEqualTo("expired");
        send(admin, true, "/api/v1/nodes/" + node + "/commands/" + second + "/resend", null, 409);
    }

    @Test
    @DisplayName("FE-117: el mensaje inmediato queda activo con una orden display_message, se cancela una vez y la duración > 1 h es 422")
    void displayMessageCreateAndCancel() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        fx.node(space);
        String admin = admin();
        String base = "/api/v1/spaces/" + space + "/display-messages";
        String ok = "{\"text\":\"Cierre a las 21:00\",\"severity\":\"warning\",\"ends_at\":\"" + Instant.now().plusSeconds(300) + "\"}";
        JsonNode created = send(admin, true, base, ok, 201);
        assertThat(created.path("status").asString()).isEqualTo("active");
        assertThat(created.path("last_command_id").isNull()).isFalse();
        send(admin, true, base, "{\"text\":\"x\",\"severity\":\"info\",\"ends_at\":\"" + Instant.now().plusSeconds(7200) + "\"}", 422);
        assertThat(send(admin, false, base, null, 200).path("items").size()).isEqualTo(1);
        String cancel = base + "/" + created.path("display_message_id").asString() + "/cancel";
        assertThat(send(admin, true, cancel, null, 200).path("status").asString()).isEqualTo("cancelled");
        send(admin, true, cancel, null, 409);
        assertThat(jdbc.sql("SELECT count(*) FROM command WHERE space_id = ? AND kind = 'clear_display'").param(space).query(Long.class)
                .single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("FE-52/RNF-10: el alta pasa a first_publish con certificado y termina con la primera publicación; GET config ya no da 404")
    void onboardingCompletesOnFirstPublishAndConfigHasDefault() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        String admin = admin();
        String csr = "-----BEGIN CERTIFICATE REQUEST-----\n" + "A".repeat(120) + "\n-----END CERTIFICATE REQUEST-----";
        String body = json.writeValueAsString(java.util.Map.of("name", "Nodo de prueba", "csr_pem", csr, "space_id", space.toString()));
        JsonNode started = send(admin, true, "/api/v1/node-onboardings", body, 202);
        assertThat(started.path("step").asString()).isEqualTo("first_publish");
        assertThat(started.path("certificate_pem").asString()).contains("CERTIFICATE");
        UUID node = UUID.fromString(started.path("node_id").asString());
        JsonNode cfg = send(admin, false, "/api/v1/nodes/" + node + "/config", null, 200);
        assertThat(cfg.path("desired").path("version").asInt()).isEqualTo(1);
        link.markOnline(node, space, Instant.now());
        JsonNode done = send(admin, false, "/api/v1/node-onboardings/" + started.path("node_onboarding_id").asString(), null, 200);
        assertThat(done.path("status").asString()).isEqualTo("completed");
        assertThat(done.path("step").asString()).isEqualTo("done");
        assertThat(jdbc.sql("SELECT status FROM node WHERE node_id = ?").param(node).query(String.class).single()).isEqualTo("active");
    }

    @Test
    @DisplayName("CAMBIO-017: style se guarda, se devuelve y va en la orden solo si viene; fuera del catálogo es 400")
    void displayMessageStyleTravelsOnlyWhenGiven() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        fx.node(space);
        String admin = admin();
        String base = "/api/v1/spaces/" + space + "/display-messages";
        String ends = Instant.now().plusSeconds(300).toString();
        JsonNode styled = send(admin, true, base,
                "{\"text\":\"Torneo\",\"severity\":\"info\",\"style\":\"announcement\",\"ends_at\":\"" + ends + "\"}", 201);
        assertThat(styled.path("style").asString()).isEqualTo("announcement");
        JsonNode plain = send(admin, true, base, "{\"text\":\"Hola\",\"severity\":\"info\",\"ends_at\":\"" + ends + "\"}", 201);
        assertThat(plain.path("style").isNull()).isTrue();
        String styleOf = "SELECT params->>'style' FROM command WHERE command_id = ?::uuid";
        assertThat(jdbc.sql(styleOf).param(styled.path("last_command_id").asString()).query(String.class).single())
                .isEqualTo("announcement");
        assertThat(jdbc.sql("SELECT params->'style' IS NOT NULL FROM command WHERE command_id = ?::uuid")
                .param(plain.path("last_command_id").asString()).query(Boolean.class).single()).isFalse();
        send(admin, true, base, "{\"text\":\"x\",\"severity\":\"info\",\"style\":\"loud\",\"ends_at\":\"" + ends + "\"}", 400);
    }
}
