package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SR-01, API1/API5: la tarea programada de órdenes no cruza espacios ni se salta las validaciones de la ruta directa. */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class CommandTaskGuardTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    CommandTaskHandler handler;

    private String operator(UUID space) throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'operator', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(user).param(space).update();
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }

    private int create(String token, UUID space, String params) throws Exception {
        String body = "{\"kind\":\"command\",\"title\":\"Aviso\",\"cron_expr\":\"0 8 * * *\",\"params\":" + params + "}";
        return mvc.perform(post("/api/v1/spaces/" + space + "/scheduled-tasks").cookie(new Cookie("__Host-session", token))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse().getStatus();
    }

    private static String message(String text, UUID node) {
        return "{\"type\":\"display_message\",\"params\":{\"text\":" + text + ",\"severity\":\"info\"}"
                + (node == null ? "" : ",\"node_id\":\"" + node + "\"") + "}";
    }

    @Test
    @DisplayName("SR-01: al guardar, un operador de A no programa órdenes a un nodo de B ni tipos, textos o nodos inválidos (400)")
    void saveRejectsCrossSpaceAndInvalidParams() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID a = fx.space(1);
        UUID b = fx.space(1);
        UUID own = fx.node(a);
        UUID foreign = fx.node(b);
        String token = operator(a);
        assertThat(create(token, a, message("\"Hola\"", foreign))).isEqualTo(400);
        assertThat(create(token, a, message("\"Hola\"", UUID.randomUUID()))).isEqualTo(400);
        assertThat(create(token, a, "{\"type\":\"inventado\",\"params\":{}}")).isEqualTo(400);
        assertThat(create(token, a, message("\"" + "x".repeat(141) + "\"", null))).isEqualTo(400);
        assertThat(create(token, a, "{\"type\":\"display_message\",\"params\":{\"severity\":\"info\"}}")).isEqualTo(400);
        assertThat(create(token, a, "{\"type\":\"play_sound\",\"params\":{}}")).isEqualTo(400);
        assertThat(create(token, a, message("\"Hola\"", own))).isEqualTo(201);
    }

    @Test
    @DisplayName("SR-01: al ejecutar, una tarea guardada con un nodo ajeno o un nodo retirado no crea orden ni mensaje")
    void runRechecksNodeSpaceAndRetired() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID a = fx.space(1);
        UUID b = fx.space(1);
        UUID foreign = fx.node(b);
        UUID retired = fx.node(a);
        jdbc.sql("UPDATE node SET status = 'retired', decommissioned_at = now() WHERE node_id = ?").param(retired).update();
        for (Map<String, Object> params : new Map[] {
                Map.of("type", "clear_display", "params", Map.of(), "node_id", foreign.toString()),
                Map.of("type", "clear_display", "params", Map.of(), "node_id", retired.toString()),
                Map.of("type", "display_message", "params", Map.of("severity", "info"), "node_id", foreign.toString())}) {
            TaskContext ctx = new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.of(a), Instant.now(), 1,
                    ZoneId.of("America/Lima"), params);
            assertThatThrownBy(() -> handler.run(ctx)).isInstanceOf(IllegalArgumentException.class);
            assertThat(jdbc.sql("SELECT count(*) FROM command WHERE origin_id = ?").param(ctx.taskRunId()).query(Long.class).single())
                    .isZero();
            assertThat(jdbc.sql("SELECT count(*) FROM display_message WHERE origin_id = ?").param(ctx.taskRunId()).query(Long.class)
                    .single()).isZero();
        }
    }
}
