package pe.edu.pucp.tesis.spazia.operations.internal.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.List;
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
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pruebas clave de FE-62 (SPEC-030 R8, R9, R12; INV-05, INV-06): solo admin, lista cerrada sin envío y vencimiento auditado. */
@SpringBootTest(properties = {"spazia.scheduling.poll-enabled=false", "spazia.operations.maintenance-session.sweep-enabled=false"})
@AutoConfigureMockMvc
class MaintenanceSessionIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;
    @Autowired
    MaintenanceSessionService service;

    @Test
    @DisplayName("INV-05 e INV-06: el operador recibe 403, un comando fuera de la lista da 400 sin orden y el diagnóstico sale con la sesión")
    void adminOnlyAndClosedList() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID node = new IngestFixture(jdbc).node(space);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        String sessions = "/api/v1/nodes/" + node + "/maintenance-sessions";
        String reason = "{\"reason\":\"Revisar la conexión del nodo\"}";

        assertThat(status(send(post(sessions), operator, reason))).isEqualTo(403);
        assertThat(status(send(post(sessions), admin, "{\"reason\":\"corto\"}"))).isEqualTo(400);
        MvcResult opened = send(post(sessions), admin, reason);
        assertThat(status(opened)).isEqualTo(201);
        String id = read(opened).get("session_id").asString();
        assertThat(status(send(post(sessions), admin, reason))).isEqualTo(409);
        String commands = "/api/v1/maintenance-sessions/" + id + "/commands";
        assertThat(status(send(post(commands), operator, "{\"type\":\"diag_clock\"}"))).isEqualTo(403);

        assertThat(status(send(post(commands), admin, "{\"type\":\"shell\",\"params\":{\"command\":\"ls\"}}"))).isEqualTo(400);
        assertThat(status(send(post(commands), admin, "{\"type\":\"diag_clock\",\"params\":{\"command\":\"ls\"}}"))).isEqualTo(400);
        assertThat(status(send(post(commands), admin, "{\"type\":\"diag_sensor_read\",\"params\":{\"variable\":\"occupancy\"}}")))
                .isEqualTo(400);
        assertThat(sessionCommands(id)).isZero();

        MvcResult sent = send(post(commands), admin, "{\"type\":\"diag_clock\"}");
        assertThat(status(sent)).isEqualTo(202);
        assertThat(read(sent).get("state").asString()).isIn("created", "sent");
        JsonNode params = json.readTree(jdbc.sql("SELECT params::text FROM command WHERE maintenance_session_id = ?")
                .param(UUID.fromString(id)).query(String.class).single());
        assertThat(params.get("session_id").asString()).isEqualTo(id);
        assertThat(read(send(get("/api/v1/maintenance-sessions/" + id), admin, null)).get("commands_used").asInt()).isEqualTo(1);
        assertThat(read(send(get(commands), admin, null))).hasSize(1);
    }

    @Test
    @DisplayName("R12 e INV-06: la sesión vencida no envía (409), queda expired y la auditoría registra apertura, comando y vencimiento")
    void expiredSessionRejectsAndIsAudited() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID node = new IngestFixture(jdbc).node(space);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        String id = read(send(post("/api/v1/nodes/" + node + "/maintenance-sessions"), admin,
                "{\"reason\":\"Diagnóstico de la cola local\"}")).get("session_id").asString();
        String commands = "/api/v1/maintenance-sessions/" + id + "/commands";
        assertThat(status(send(post(commands), admin, "{\"type\":\"diag_queue_status\"}"))).isEqualTo(202);

        jdbc.sql("UPDATE maintenance_session SET opened_at = now() - interval '40 minutes', expires_at = now() - interval '10 minutes'"
                + " WHERE session_id = ?").param(UUID.fromString(id)).update();
        assertThat(service.sweep()).isGreaterThanOrEqualTo(1);

        assertThat(status(send(post(commands), admin, "{\"type\":\"diag_clock\"}"))).isEqualTo(409);
        assertThat(sessionCommands(id)).isEqualTo(1);
        assertThat(read(send(get("/api/v1/maintenance-sessions/" + id), admin, null)).get("state").asString()).isEqualTo("expired");
        assertThat(status(send(post("/api/v1/maintenance-sessions/" + id + "/close"), admin, null))).isEqualTo(409);
        List<String> actions = jdbc.sql("SELECT action FROM audit_log WHERE entity_id = ? ORDER BY ts, action")
                .param(UUID.fromString(id)).query(String.class).list();
        assertThat(actions).containsExactlyInAnyOrder("operations.maintenance_session.opened",
                "operations.maintenance_session.command_sent", "operations.maintenance_session.expired");
    }

    @Test
    @DisplayName("ADR-0025: cerrar o vencer la sesión vence en la misma transacción sus órdenes que el nodo aún no recibió")
    void closingOrExpiringCancelsPendingCommands() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID node = new IngestFixture(jdbc).node(space);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        String sessions = "/api/v1/nodes/" + node + "/maintenance-sessions";
        String reason = "{\"reason\":\"Reinicio programado del agente\"}";

        String closed = read(send(post(sessions), admin, reason)).get("session_id").asString();
        assertThat(status(send(post("/api/v1/maintenance-sessions/" + closed + "/commands"), admin, "{\"type\":\"restart_service\"}")))
                .isEqualTo(202);
        assertThat(commandStates(closed)).hasSize(1).allMatch(s -> s.startsWith("created|") || s.startsWith("sent|"));
        assertThat(status(send(post("/api/v1/maintenance-sessions/" + closed + "/close"), admin, null))).isEqualTo(200);
        assertThat(commandStates(closed)).containsExactly("expired|session_ended");

        String expired = read(send(post(sessions), admin, reason)).get("session_id").asString();
        assertThat(status(send(post("/api/v1/maintenance-sessions/" + expired + "/commands"), admin, "{\"type\":\"sync_time\"}")))
                .isEqualTo(202);
        jdbc.sql("UPDATE maintenance_session SET opened_at = now() - interval '40 minutes', expires_at = now() - interval '10 minutes'"
                + " WHERE session_id = ?").param(UUID.fromString(expired)).update();
        assertThat(service.sweep()).isGreaterThanOrEqualTo(1);
        assertThat(commandStates(expired)).containsExactly("expired|session_ended");
    }

    private List<String> commandStates(String id) {
        return jdbc.sql("SELECT state || '|' || coalesce(result_code, '') FROM command WHERE maintenance_session_id = ?")
                .param(UUID.fromString(id)).query(String.class).list();
    }

    private int sessionCommands(String id) {
        return jdbc.sql("SELECT count(*) FROM command WHERE maintenance_session_id = ?").param(UUID.fromString(id))
                .query(Integer.class).single();
    }

    private MvcResult send(AbstractMockHttpServletRequestBuilder<?> request, SessionFixture.Person who, String body) throws Exception {
        request.cookie(new Cookie("__Host-session", who.token())).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn();
    }

    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private JsonNode read(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }
}
