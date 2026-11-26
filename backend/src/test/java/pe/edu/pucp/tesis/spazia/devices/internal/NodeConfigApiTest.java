package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** R24 / CP-15, R4, decisión 8 del lote: configuración por el Shadow y directorio de nodos, con su alcance por espacio. */
@SpringBootTest
@AutoConfigureMockMvc
class NodeConfigApiTest {

    private static final String DOC = "{\"schema\":\"node-config/2\",\"version\":%d}";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DeviceGateway gateway;

    JsonMapper json = JsonMapper.builder().build();

    private String session(String role, UUID... assigned) throws Exception {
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
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder b, String token, String body) {
        b.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        return body == null ? b : b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private int status(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b).andReturn().getResponse().getStatus();
    }

    private JsonNode body(MockHttpServletRequestBuilder b) throws Exception {
        return json.readTree(mvc.perform(b).andReturn().getResponse().getContentAsString());
    }

    private UUID assignedNode(UUID space) {
        UUID node = new IngestFixture(jdbc).node(space);
        return node;
    }

    @Test
    @DisplayName("CP-15 / R24: 9 KB y documento fuera de node-config/2 dan 422 sin tocar el Shadow; lo válido sube de a una versión")
    void configIsValidatedBeforeTheShadow() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = assignedNode(space);
        String admin = session("admin");
        String url = "/api/v1/nodes/" + node + "/config";
        InMemoryDeviceGateway shadow = (InMemoryDeviceGateway) gateway;

        String big = "{\"schema\":\"node-config/2\",\"version\":1,\"extra\":\"" + "x".repeat(9000) + "\"}";
        assertThat(status(with(put(url), admin, big))).isEqualTo(422);
        assertThat(status(with(put(url), admin, "{\"schema\":\"otro\",\"version\":1}"))).isEqualTo(422);
        assertThat(shadow.shadowWrites()).doesNotContain(node);

        assertThat(status(with(put(url), admin, DOC.formatted(2)))).as("la versión debe ser la vigente + 1").isEqualTo(409);
        assertThat(status(with(put(url), admin, DOC.formatted(1)))).isEqualTo(202);
        assertThat(shadow.shadowWrites()).containsOnlyOnce(node);

        assertThat(body(with(get(url), admin, null)).path("in_sync").asBoolean()).isFalse();
        shadow.report(node, "{\"config_version\":1,\"agent_version\":\"1.0.0\",\"capabilities\":{\"variables\":[],\"modules\":{}}}");
        JsonNode view = body(with(get(url), admin, null));
        assertThat(view.path("desired").path("version").asInt()).isEqualTo(1);
        assertThat(view.path("in_sync").asBoolean()).isTrue();
        // Sin Shadow reportado, el config_version del latido con la versión deseada también confirma (R24).
        shadow.report(node, "{\"agent_version\":\"1.0.0\"}");
        assertThat(body(with(get(url), admin, null)).path("in_sync").asBoolean()).isFalse();
        jdbc.sql("UPDATE node SET config_version = 1 WHERE node_id = ?").param(node).update();
        assertThat(body(with(get(url), admin, null)).path("in_sync").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("R4 / DLT-036: la ruta espejo exige nodo del espacio (404) y la global es de admin (403 para operator)")
    void mirrorAndGlobalRoutes() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID mine = fx.space(1);
        UUID other = fx.space(1);
        UUID node = assignedNode(mine);
        String operator = session("operator", mine);

        assertThat(status(with(put("/api/v1/spaces/" + mine + "/nodes/" + node + "/config"), operator, DOC.formatted(1)))).isEqualTo(202);
        assertThat(status(with(put("/api/v1/spaces/" + other + "/nodes/" + node + "/config"), operator, DOC.formatted(2)))).isEqualTo(403);
        assertThat(status(with(put("/api/v1/nodes/" + node + "/config"), operator, DOC.formatted(2)))).isEqualTo(403);
        assertThat(status(with(get("/api/v1/nodes/" + node + "/config"), operator, null))).as("lectura global acotada").isEqualTo(200);
        String stranger = session("operator", other);
        assertThat(status(with(get("/api/v1/nodes/" + node + "/config"), stranger, null))).isEqualTo(404);
        assertThat(status(with(get("/api/v1/nodes/" + node), stranger, null))).isEqualTo(404);
    }

    @Test
    @DisplayName("Decisión 8: registerNode genera node_id con thing_name = node_id; un nodo por espacio (409); link_state solo online u offline")
    void registerAssignAndLinkState() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        String admin = session("admin");

        JsonNode created = body(with(post("/api/v1/nodes"), admin, "{\"hardware_model\":\"pi5\",\"has_camera\":true,\"is_emulated\":true}"));
        UUID node = UUID.fromString(created.path("node_id").asString());
        assertThat(created.path("status").asString()).isEqualTo("provisioned");
        assertThat(created.path("is_emulated").asBoolean()).isTrue();
        assertThat(jdbc.sql("SELECT thing_name FROM node WHERE node_id = ?").param(node).query(String.class).single())
                .isEqualTo(node.toString());

        assertThat(status(with(put("/api/v1/nodes/" + node + "/assignment"), admin, "{\"space_id\":\"" + space + "\"}"))).isEqualTo(200);
        UUID second = UUID.fromString(body(with(post("/api/v1/nodes"), admin, "{\"hardware_model\":\"pi5\",\"has_camera\":false}"))
                .path("node_id").asString());
        assertThat(status(with(put("/api/v1/nodes/" + second + "/assignment"), admin, "{\"space_id\":\"" + space + "\"}"))).isEqualTo(409);
        assertThat(status(with(post("/api/v1/nodes"), admin, "{\"has_camera\":false}"))).isEqualTo(400);

        assertThatThrownBy(() -> jdbc.sql("UPDATE node SET link_state = 'dormant' WHERE node_id = ?").param(node).update())
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_node_link_state");
    }
}
