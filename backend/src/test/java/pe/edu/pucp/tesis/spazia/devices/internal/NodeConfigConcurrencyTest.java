package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.ShadowVersionConflictException;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AUD-F1-15 (versión esperada del Shadow, 409) e IUI-F1-19 ({@code Node.config_sync} sin consultar el Shadow por nodo). */
@SpringBootTest
@AutoConfigureMockMvc
class NodeConfigConcurrencyTest {

    private static final String DOC = "{\"schema\":\"node-config/2\",\"version\":%d}";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DeviceGateway gateway;

    JsonMapper json = JsonMapper.builder().build();

    private String adminSession() throws Exception {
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

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder b, String token, String body) {
        b.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        return body == null ? b : b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    @DisplayName("AUD-F1-15: dos publicaciones simultáneas con la misma versión dan un 202 y un 409; con versión del Shadow vieja, el puerto rechaza")
    void simultaneousPublicationsConflict() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID node = fx.node(fx.space(1));
        String admin = adminSession();
        String url = "/api/v1/nodes/" + node + "/config";
        Callable<Integer> publish = () -> mvc.perform(with(put(url), admin, DOC.formatted(1))).andReturn().getResponse().getStatus();
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Integer> statuses = pool.invokeAll(List.of(publish, publish)).stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).sorted().toList();
            assertThat(statuses).containsExactly(202, 409);
        }
        // El Shadow ya está en la versión 1: escribir esperando la 0 es la carrera perdida.
        String doc = "{\"state\":{\"desired\":" + DOC.formatted(2) + "}}";
        assertThatThrownBy(() -> gateway.writeConfigShadow(node, doc, 0)).isInstanceOf(ShadowVersionConflictException.class);
        gateway.writeConfigShadow(node, doc, 1);
    }

    @Test
    @DisplayName("IUI-F1-19: Node.config_sync sale de la fila del nodo: nulo sin publicar, pending con versión distinta e in_sync al coincidir")
    void configSyncComesFromTheNodeRow() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID node = fx.node(fx.space(1));
        String admin = adminSession();
        jdbc.sql("UPDATE node SET last_seen_at = now() WHERE node_id = ?").param(node).update();
        assertThat(sync(node, admin)).isNull();

        assertThat(mvc.perform(with(put("/api/v1/nodes/" + node + "/config"), admin, DOC.formatted(1))).andReturn().getResponse()
                .getStatus()).isEqualTo(202);
        assertThat(sync(node, admin)).isEqualTo("pending");

        jdbc.sql("UPDATE node SET config_version = 1 WHERE node_id = ?").param(node).update();
        assertThat(sync(node, admin)).isEqualTo("in_sync");
    }

    private String sync(UUID node, String admin) throws Exception {
        JsonNode view = json.readTree(mvc.perform(with(get("/api/v1/nodes/" + node), admin, null)).andReturn().getResponse()
                .getContentAsString());
        return view.path("config_sync").isNull() ? null : view.path("config_sync").asString();
    }
}
