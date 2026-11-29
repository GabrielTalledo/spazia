package pe.edu.pucp.tesis.spazia.operations.internal.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pruebas clave de SPEC-029: ámbito, historial y lista (R2, R3, R10), enlaces (R5), incidencias (R7-R9) y vencimiento (R13). */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class BoardFlowIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;
    @Autowired
    List<ScheduledTaskHandler> handlers;

    @Test
    @DisplayName("INV-05 y R2, R3, R10: ámbito 403, responsable ajeno 422, tres estados con historial y lista incompleta 422")
    void boardScopeHistoryAndChecklist() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID other = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space);
        SessionFixture.Person stranger = SessionFixture.create(jdbc, "operator", other);
        String items = "/api/v1/spaces/" + space + "/work-items";
        String body = "{\"title\":\"Revisar red\",\"status\":\"todo\",\"priority\":\"high\",\"checks\":[\"Tensar\"]}";

        assertThat(status(send(post(items), stranger, body))).isEqualTo(403);
        assertThat(status(send(get(items), SessionFixture.create(jdbc, "user"), null))).isEqualTo(403);
        assertThat(status(send(post(items), operator, "{\"title\":\"X\",\"status\":\"todo\",\"priority\":\"low\",\"assignee_id\":\""
                + stranger.id() + "\"}"))).isEqualTo(422);
        String id = read(send(post(items), operator, body)).get("work_item_id").asString();
        String item = items + "/" + id;
        assertThat(status(send(get("/api/v1/spaces/" + other + "/work-items/" + id), stranger, null))).isEqualTo(404);

        assertThat(status(send(patch(item), operator, "{\"status\":\"in_progress\"}"))).isEqualTo(200);
        assertThat(status(send(patch(item), operator, "{\"status\":\"done\"}"))).isEqualTo(422);
        String check = read(send(get(item + "/checks"), operator, null)).get(0).get("check_id").asString();
        assertThat(status(send(patch(item + "/checks/" + check), operator, "{\"done\":true}"))).isEqualTo(200);
        assertThat(read(send(patch(item), operator, "{\"status\":\"done\"}")).get("closed_at").isNull()).isFalse();
        assertThat(status(send(patch(item), operator, "{\"title\":\"Otra\"}"))).isEqualTo(409);

        assertThat(count("SELECT count(*) FROM work_item_event WHERE work_item_id = ? AND kind = 'status_changed' AND actor_id IS NOT NULL",
                UUID.fromString(id))).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'operations.work_item.status_changed' AND entity_id::text = ?",
                id)).isEqualTo(2);
        assertThat(read(send(get("/api/v1/work-items"), operator, null)).get("items").size()).isEqualTo(1);
    }

    @Test
    @DisplayName("R5: tarea desde alerta enlaza en ambos sentidos; segunda abierta 409; alerta de otro espacio 404")
    void taskFromAlert() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID other = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space, other);
        UUID alert = alert(space);
        String links = "/api/v1/spaces/" + space + "/alerts/" + alert + "/work-items";

        JsonNode created = read(send(post(links), operator, null));
        assertThat(created.get("alert_id").asString()).isEqualTo(alert.toString());
        assertThat(read(send(get(links), operator, null)).get(0).get("work_item_id")).isEqualTo(created.get("work_item_id"));
        MvcResult again = send(post(links), operator, null);
        assertThat(status(again)).isEqualTo(409);
        assertThat(again.getResponse().getHeader("Location")).endsWith(created.get("work_item_id").asString());
        assertThat(read(again).get("work_item_id")).isEqualTo(created.get("work_item_id"));
        assertThat(read(again).get("code").asString()).isEqualTo("work_item_already_open");
        assertThat(status(send(post("/api/v1/spaces/" + other + "/alerts/" + alert + "/work-items"), operator, null))).isEqualTo(404);
        assertThat(status(send(post("/api/v1/spaces/" + space + "/work-items"), operator,
                "{\"title\":\"X\",\"status\":\"todo\",\"priority\":\"low\",\"alert_id\":\"" + alert + "\"}"))).isEqualTo(422);
    }

    @Test
    @DisplayName("R6 y R11: la incidencia pasa a en curso y a resuelta con su tarea; cerrada, la lista no se edita (409)")
    void taskFromIncidentAndClosedChecklist() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space);
        String incidents = "/api/v1/spaces/" + space + "/incidents";
        String incident = incidents + "/" + read(send(post(incidents), SessionFixture.create(jdbc, "user"),
                "{\"category\":\"infrastructure\",\"description\":\"Luminaria rota en la losa\"}")).get("incident_id").asString();

        JsonNode created = read(send(post(incident + "/work-items"), operator, "{\"checks\":[\"Cambiar foco\"]}"));
        JsonNode linked = read(send(get(incident), operator, null));
        assertThat(linked.get("status").asString()).isEqualTo("in_progress");
        assertThat(linked.get("work_item").get("work_item_id")).isEqualTo(created.get("work_item_id"));
        MvcResult again = send(post(incident + "/work-items"), operator, null);
        assertThat(status(again)).isEqualTo(409);
        assertThat(read(again).get("work_item_id")).isEqualTo(created.get("work_item_id"));

        String item = "/api/v1/spaces/" + space + "/work-items/" + created.get("work_item_id").asString();
        String check = item + "/checks/" + read(send(get(item + "/checks"), operator, null)).get(0).get("check_id").asString();
        assertThat(status(send(patch(check), operator, "{\"done\":true}"))).isEqualTo(200);
        assertThat(status(send(patch(item), operator, "{\"status\":\"done\"}"))).isEqualTo(200);
        assertThat(read(send(get(incident), operator, null)).get("status").asString()).isEqualTo("resolved");

        assertThat(status(send(post(item + "/checks"), operator, "{\"label\":\"Otro\"}"))).isEqualTo(409);
        assertThat(status(send(patch(check), operator, "{\"done\":false}"))).isEqualTo(409);
        assertThat(status(send(delete(check), operator, null))).isEqualTo(409);
        assertThat(read(send(get(item + "/checks"), operator, null)).size()).isEqualTo(1);
    }

    @Test
    @DisplayName("DLT-028: la escritura 31 del minuto responde 429 con Retry-After y no deja cambios; otra persona sigue")
    void writeRateLimit() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space);
        String items = "/api/v1/spaces/" + space + "/work-items";
        String comments = items + "/" + read(send(post(items), operator,
                "{\"title\":\"Barrer\",\"status\":\"todo\",\"priority\":\"low\"}")).get("work_item_id").asString() + "/comments";
        // Cubo ya en 29 y con ventana futura: el resultado no depende de en qué segundo corra la prueba.
        jdbc.sql("INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES ('work_write', ?, 29,"
                + " now() + interval '1 hour')").param(operator.id().toString()).update();

        assertThat(status(send(post(comments), operator, "{\"body\":\"Uno\"}"))).isEqualTo(201);
        MvcResult limited = send(post(comments), operator, "{\"body\":\"Dos\"}");
        assertThat(status(limited)).isEqualTo(429);
        assertThat(limited.getResponse().getHeader("Retry-After")).isNotBlank();
        assertThat(read(send(get(comments), operator, null)).get("items").size()).isEqualTo(1);
        assertThat(status(send(post(comments), SessionFixture.create(jdbc, "operator", space), "{\"body\":\"Tres\"}")))
                .isEqualTo(201);
    }

    @Test
    @DisplayName("R7-R9: adjunto 415 sin filas, aviso solo a operadores del espacio, ajena 404 y sexto reporte 429")
    void incidents() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID other = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space);
        SessionFixture.Person elsewhere = SessionFixture.create(jdbc, "operator", other);
        SessionFixture.Person reporter = SessionFixture.create(jdbc, "user");
        String path = "/api/v1/spaces/" + space + "/incidents";
        String body = "{\"category\":\"cleanliness\",\"description\":\"Hay vidrios rotos en la banca\"}";

        MvcResult attached = mvc.perform(multipart(path).file(new MockMultipartFile("file", "a.png", "image/png", new byte[] {1}))
                .cookie(new Cookie("__Host-session", reporter.token())).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t")).andReturn();
        assertThat(status(attached)).isEqualTo(415);
        assertThat(count("SELECT count(*) FROM incident WHERE space_id = ?", space)).isZero();

        String id = read(send(post(path), reporter, body)).get("incident_id").asString();
        await().atMost(Duration.ofSeconds(20)).until(() -> count(
                "SELECT count(*) FROM notification WHERE source_kind = 'incident' AND source_id = ? AND channel = 'platform'",
                UUID.fromString(id)) == 1);
        assertThat(count("SELECT count(*) FROM notification WHERE recipient_id = ?", operator.id())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM notification WHERE recipient_id = ?", elsewhere.id())).isZero();
        assertThat(status(send(get(path + "/" + id), reporter, null))).isEqualTo(200);
        assertThat(status(send(get(path + "/" + id), SessionFixture.create(jdbc, "user"), null))).isEqualTo(404);
        assertThat(status(send(get(path + "/" + id), elsewhere, null))).isEqualTo(403);
        for (int i = 0; i < 4; i++) {
            assertThat(status(send(post(path), reporter, body))).isEqualTo(201);
        }
        assertThat(status(send(post(path), reporter, body))).isEqualTo(429);
    }

    @Test
    @DisplayName("R13: con reloj fijo, un recordatorio al vencer y un escalamiento a las 24 horas, una sola vez cada uno")
    void overdueStages() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        SessionFixture.Person operator = SessionFixture.create(jdbc, "operator", space);
        SessionFixture.Person admin = SessionFixture.create(jdbc, "admin");
        String id = read(send(post("/api/v1/spaces/" + space + "/work-items"), operator,
                "{\"title\":\"Pintar\",\"status\":\"todo\",\"priority\":\"low\",\"due_on\":\"2026-01-10\",\"assignee_id\":\""
                        + operator.id() + "\"}")).get("work_item_id").asString();
        Instant due = Instant.parse("2026-01-11T12:00:00Z");

        escalate(Instant.parse("2026-01-10T23:00:00Z"));
        assertThat(stages(id)).isEmpty();
        escalate(due);
        escalate(due.plus(Duration.ofHours(23)));
        assertThat(stages(id)).containsExactly("reminder_sent");
        escalate(due.plus(Duration.ofHours(24)));
        escalate(due.plus(Duration.ofHours(48)));
        assertThat(stages(id)).containsExactly("reminder_sent", "escalated");
        await().atMost(Duration.ofSeconds(20)).until(() -> count("SELECT count(*) FROM notification WHERE recipient_id = ?"
                + " AND template_code = 'work_item_overdue' AND channel = 'platform'", admin.id()) >= 1);
        // Asignación más recordatorio para la persona responsable.
        await().atMost(Duration.ofSeconds(20)).until(() -> count(
                "SELECT count(*) FROM notification WHERE recipient_id = ? AND channel = 'platform'", operator.id()) == 2);
    }

    private void escalate(Instant at) throws Exception {
        handlers.stream().filter(h -> h.type() == TaskType.WORK_ITEM_ESCALATION).findFirst().orElseThrow().run(new TaskContext(
                UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), at.atOffset(ZoneOffset.UTC).toInstant(), 1,
                ZoneId.of("America/Lima"), Map.of()));
    }

    private List<String> stages(String id) {
        return jdbc.sql("SELECT kind FROM work_item_event WHERE work_item_id = ? AND kind IN ('reminder_sent', 'escalated')"
                + " ORDER BY created_at").param(UUID.fromString(id)).query(String.class).list();
    }

    private UUID alert(UUID space) {
        UUID rule = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO alert_rule (alert_rule_id, space_id, source, operator, hold_seconds, hysteresis, severity, enabled)
                VALUES (?, ?, 'node_silence', 'above', 0, 0, 'high', false)
                """).params(rule, space).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO alert (alert_id, space_id, alert_rule_id, state, severity, opened_at) VALUES (?, ?, ?, 'open', 'high', now())")
                .params(id, space, rule).update();
        return id;
    }

    private int count(String sql, Object value) {
        return jdbc.sql(sql).param(value).query(Integer.class).single();
    }

    private MvcResult send(AbstractMockHttpServletRequestBuilder<?> request, SessionFixture.Person who, String body) throws Exception {
        request.cookie(new Cookie("__Host-session", who.token())).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t");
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
