package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** R25 / INV-08 / CP-16, R26, R27 / INV-15: ciclo de órdenes, estado de enlace y corte manual con TOTP, contra la base real. */
@SpringBootTest
@AutoConfigureMockMvc
class NodeLifecycleApiTest {

    private static final String DISPLAY = "{\"type\":\"display_message\",\"params\":{\"text\":\"Hola\",\"severity\":\"info\",\"ttl_s\":30}}";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    InMemoryDeviceGateway gateway;

    @Autowired
    CommandService commands;

    @Autowired
    LinkService link;

    JsonMapper json = JsonMapper.builder().build();

    private String session(String role, boolean mfa, UUID... assigned) throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', :role, 'active')
                """).param("u", user).param("email", user + "@example.org").param("role", role).update();
        for (UUID space : assigned) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(user).param(space).update();
        }
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', :mfa, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).param("mfa", mfa).update();
        return token;
    }

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder b, String token, String body) {
        b.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        return body == null ? b : b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MvcResult run(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b).andReturn();
    }

    private String stateOf(UUID command) {
        return jdbc.sql("SELECT state FROM command WHERE command_id = ?").param(command).query(String.class).single();
    }

    @Test
    @DisplayName("R25 / INV-08: vigencia 60 s, acuses en orden, tardío ignorado, 3 reenvíos con el mismo command_id y 11.ª orden del minuto en 429")
    void commandLifecycle() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID node = new IngestFixture(jdbc).node(space);
        String operator = session("operator", false, space);
        String url = "/api/v1/spaces/" + space + "/nodes/" + node + "/commands";

        MvcResult sent = run(with(post(url), operator, DISPLAY));
        assertThat(sent.getResponse().getStatus()).isEqualTo(202);
        JsonNode created = json.readTree(sent.getResponse().getContentAsString());
        UUID id = UUID.fromString(created.path("command_id").asString());
        assertThat(created.path("class").asString()).isEqualTo("interactive");
        assertThat(Instant.parse(created.path("expires_at").asString()).getEpochSecond()
                - Instant.parse(created.path("created_at").asString()).getEpochSecond()).isEqualTo(60);
        assertThat(stateOf(id)).isEqualTo("sent");

        // Sin acuse y con la espera cumplida se reenvía con el mismo command_id; nunca más de 3 veces.
        for (int i = 1; i <= 4; i++) {
            jdbc.sql("UPDATE command SET sent_at = now() - interval '1 minute' WHERE command_id = ?").param(id).update();
            commands.resendDue();
        }
        assertThat(jdbc.sql("SELECT attempts FROM command WHERE command_id = ?").param(id).query(Integer.class).single()).isEqualTo(3);
        assertThat(gateway.published().stream().filter(m -> m.contains(id.toString())).count()).isEqualTo(4);

        Instant now = Instant.now();
        commands.onAck(node, id, "received", null, null, now);
        commands.onAck(node, id, "executing", null, null, now);
        commands.onAck(node, id, "succeeded", null, null, now);
        assertThat(stateOf(id)).isEqualTo("succeeded");
        commands.onAck(node, id, "executing", null, null, now);
        assertThat(stateOf(id)).as("nunca retrocede").isEqualTo("succeeded");

        // Orden vencida: un succeeded posterior se ignora.
        UUID late = UUID.fromString(json.readTree(run(with(post(url), operator, DISPLAY)).getResponse().getContentAsString())
                .path("command_id").asString());
        jdbc.sql("UPDATE command SET expires_at = now() - interval '1 second' WHERE command_id = ?").param(late).update();
        commands.expireDue();
        assertThat(stateOf(late)).isEqualTo("expired");
        commands.onAck(node, late, "succeeded", null, null, now);
        assertThat(stateOf(late)).isEqualTo("expired");

        // Ya van 2 órdenes: la 11.ª del minuto de la misma persona da 429 con Retry-After.
        int last = 0;
        MvcResult limited = null;
        for (int i = 0; i < 9; i++) {
            limited = run(with(post(url), operator, DISPLAY));
            last = limited.getResponse().getStatus();
        }
        assertThat(last).isEqualTo(429);
        assertThat(limited.getResponse().getHeader("Retry-After")).isNotBlank();

        // Lectura global acotada: un operador de otro espacio no ve la orden.
        String stranger = session("operator", false, new IngestFixture(jdbc).space(1));
        assertThat(run(with(get("/api/v1/nodes/" + node + "/commands/" + id), stranger, null)).getResponse().getStatus()).isEqualTo(404);
        assertThat(run(with(get("/api/v1/nodes/" + node + "/commands/" + id), operator, null)).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("R26: a 659 s sigue online, a 661 s pasa a offline una sola vez y el primer latido lo devuelve a online")
    void linkTransitionsOnce() {
        UUID node = new IngestFixture(jdbc).node(new IngestFixture(jdbc).space(1));
        jdbc.sql("UPDATE node SET link_state = 'online', last_seen_at = now() - interval '659 seconds' WHERE node_id = ?").param(node).update();
        link.sweepOffline();
        assertThat(jdbc.sql("SELECT link_state FROM node WHERE node_id = ?").param(node).query(String.class).single()).isEqualTo("online");

        jdbc.sql("UPDATE node SET last_seen_at = now() - interval '661 seconds' WHERE node_id = ?").param(node).update();
        assertThat(link.sweepOffline()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.sql("SELECT link_state FROM node WHERE node_id = ?").param(node).query(String.class).single()).isEqualTo("offline");
        link.sweepOffline();
        link.markOnline(node, null, Instant.now());
        assertThat(jdbc.sql("SELECT link_state FROM node WHERE node_id = ?").param(node).query(String.class).single()).isEqualTo("online");
    }

    @Test
    @DisplayName("INV-15 / R27: cortar y reactivar exige TOTP reciente (403 sin él), llama al adaptador una vez y audita cada acción")
    void manualQuarantine() throws Exception {
        UUID node = new IngestFixture(jdbc).node(new IngestFixture(jdbc).space(1));
        String plain = session("admin", false);
        String verified = session("admin", true);
        String cut = "/api/v1/nodes/" + node + "/quarantine";

        assertThat(run(with(post(cut), plain, null)).getResponse().getStatus()).isEqualTo(403);
        assertThat(run(with(post(cut), verified, null)).getResponse().getStatus()).isEqualTo(200);
        assertThat(gateway.deactivated().stream().filter(node::equals).count()).isEqualTo(1);
        assertThat(run(with(post(cut), verified, null)).getResponse().getStatus()).isEqualTo(409);

        assertThat(run(with(post(cut + "/release"), plain, null)).getResponse().getStatus()).isEqualTo(403);
        assertThat(gateway.activated()).doesNotContain(node);
        assertThat(run(with(post(cut + "/release"), verified, null)).getResponse().getStatus()).isEqualTo(200);
        assertThat(gateway.activated().stream().filter(node::equals).count()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_id = ? AND action IN ('node.quarantine', 'node.release')")
                .param(node).query(Long.class).single()).isEqualTo(2);
    }
}
