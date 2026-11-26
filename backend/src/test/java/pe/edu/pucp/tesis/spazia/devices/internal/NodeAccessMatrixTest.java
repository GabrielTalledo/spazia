package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/**
 * INV-05 / DLT-036 / DLT-037: matriz rol × operación de {@code devices}. Cada celda usa un nodo nuevo asignado al espacio A y comprueba
 * el código esperado de {@code user}, {@code operator} de A, {@code operator} de B y {@code admin} sobre las rutas espejo
 * ({@code /spaces/{space_id}/nodes/{node_id}/…}) y las globales. Las capturas ({@code /snapshots}) son de la fase F3 y no tienen ruta
 * todavía: no entran en la matriz.
 */
@SpringBootTest
@AutoConfigureMockMvc
class NodeAccessMatrixTest {

    private static final String DISPLAY = "{\"type\":\"display_message\",\"params\":{\"text\":\"Hola\",\"severity\":\"info\",\"ttl_s\":30}}";
    private static final String CONFIG = "{\"schema\":\"node-config/2\",\"version\":1}";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    InMemoryDeviceGateway gateway;

    /** Orden de los códigos: user, operator de A, operator de B, admin. */
    static Stream<Arguments> cells() {
        return Stream.of(
                // Configuración: la lectura global del operator se acota a sus espacios; la escritura global es solo del admin.
                Arguments.of("getConfig global", 403, 200, 404, 200),
                Arguments.of("putConfig global", 403, 403, 403, 202),
                Arguments.of("putConfig espejo", 403, 202, 403, 202),
                Arguments.of("putConfig espejo con nodo de otro espacio", 403, 404, 403, 404),
                // Órdenes.
                Arguments.of("sendCommand global", 403, 403, 403, 202),
                Arguments.of("sendCommand espejo", 403, 202, 403, 202),
                Arguments.of("sendCommand espejo con nodo de otro espacio", 403, 404, 403, 404),
                Arguments.of("listCommands global", 403, 200, 404, 200),
                Arguments.of("getCommand global", 403, 200, 404, 200),
                // Corte y reactivación (admin con TOTP reciente).
                Arguments.of("quarantine global", 403, 403, 403, 200),
                Arguments.of("release global", 403, 403, 403, 409),
                // Nodos.
                Arguments.of("listNodes global", 403, 200, 200, 200),
                Arguments.of("getNode global", 403, 200, 404, 200),
                Arguments.of("registerNode global", 403, 403, 403, 201),
                Arguments.of("updateNode global", 403, 403, 403, 200),
                Arguments.of("assignNode global", 403, 403, 403, 200),
                // Latidos y eventos.
                Arguments.of("listHeartbeats global", 403, 200, 404, 200),
                Arguments.of("listNodeEvents global", 403, 200, 404, 200));
    }

    @ParameterizedTest(name = "{0}: user {1}, operator A {2}, operator B {3}, admin {4}")
    @MethodSource("cells")
    @DisplayName("INV-05: cada celda de la matriz da el código esperado")
    void matrix(String operation, int user, int operatorA, int operatorB, int admin) throws Exception {
        String[] roles = {"user", "operator-a", "operator-b", "admin"};
        int[] expected = {user, operatorA, operatorB, admin};
        for (int i = 0; i < roles.length; i++) {
            IngestFixture fx = new IngestFixture(jdbc);
            UUID spaceA = fx.space(1);
            UUID spaceB = fx.space(1);
            UUID node = fx.node(spaceA);
            UUID otherNode = fx.node(spaceB);
            String token = switch (roles[i]) {
                case "user" -> session("user", false);
                case "operator-a" -> session("operator", false, spaceA);
                case "operator-b" -> session("operator", false, spaceB);
                default -> session("admin", true);
            };
            UUID command = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO command (command_id, node_id, space_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at)
                    VALUES (:c, :n, :s, 'clear_display', 'interactive', '{}'::jsonb, 'sent', 'user', gen_random_uuid(), now(), now() + interval '60 seconds')
                    """).param("c", command).param("n", node).param("s", spaceA).update();
            gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"schema\":\"node-config/2\",\"version\":1}}}");
            int status = mvc.perform(request(operation, token, spaceA, node, otherNode, command)).andReturn().getResponse().getStatus();
            assertThat(status).as("%s como %s", operation, roles[i]).isEqualTo(expected[i]);
        }
    }

    private MockHttpServletRequestBuilder request(String operation, String token, UUID spaceA, UUID node, UUID otherNode, UUID command) {
        String base = "/api/v1/nodes/" + node;
        String mirror = "/api/v1/spaces/" + spaceA + "/nodes/";
        // El borrador de configuración parte de la versión 1 sembrada: la escritura propone la 2.
        String next = CONFIG.replace("\"version\":1", "\"version\":2");
        MockHttpServletRequestBuilder b = switch (operation) {
            case "getConfig global" -> get(base + "/config");
            case "putConfig global" -> put(base + "/config").contentType(MediaType.APPLICATION_JSON).content(next);
            case "putConfig espejo" -> put(mirror + node + "/config").contentType(MediaType.APPLICATION_JSON).content(next);
            case "putConfig espejo con nodo de otro espacio" ->
                    put(mirror + otherNode + "/config").contentType(MediaType.APPLICATION_JSON).content(next);
            case "sendCommand global" -> post(base + "/commands").contentType(MediaType.APPLICATION_JSON).content(DISPLAY);
            case "sendCommand espejo" -> post(mirror + node + "/commands").contentType(MediaType.APPLICATION_JSON).content(DISPLAY);
            case "sendCommand espejo con nodo de otro espacio" ->
                    post(mirror + otherNode + "/commands").contentType(MediaType.APPLICATION_JSON).content(DISPLAY);
            case "listCommands global" -> get(base + "/commands");
            case "getCommand global" -> get(base + "/commands/" + command);
            case "quarantine global" -> post(base + "/quarantine");
            case "release global" -> post(base + "/quarantine/release");
            case "listNodes global" -> get("/api/v1/nodes");
            case "getNode global" -> get(base);
            case "registerNode global" -> post("/api/v1/nodes").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"hardware_model\":\"rpi5\",\"has_camera\":true,\"is_emulated\":true}");
            case "updateNode global" -> patch(base).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"maintenance\"}");
            case "assignNode global" -> put(base + "/assignment").contentType(MediaType.APPLICATION_JSON).content("{\"space_id\":null}");
            case "listHeartbeats global" -> get(base + "/heartbeats");
            case "listNodeEvents global" -> get(base + "/events");
            default -> throw new IllegalArgumentException(operation);
        };
        return b.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
    }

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
}
