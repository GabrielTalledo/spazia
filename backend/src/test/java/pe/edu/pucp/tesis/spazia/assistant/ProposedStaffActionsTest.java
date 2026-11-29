package pe.edu.pucp.tesis.spazia.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ScriptedModelPort;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/**
 * Acciones de T-21 (SPEC-028 R11, R15; FE-75, INV-09, INV-05): aviso, tarea y mensaje de pantalla no tienen efecto al proponerse, la
 * confirmación produce exactamente un efecto, sin autoridad sobre el espacio responde 403 y {@code create_closure} se rechaza.
 */
@SpringBootTest(properties = {"spazia.assistant.provider=scripted", "spazia.assistant.rate.per-user-per-minute=100",
        "spazia.assistant.rate.per-ip-per-minute=1000"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ProposedStaffActionsTest {

    private static final Map<String, Map<String, Object>> ACTIONS = Map.of(
            "create_notice", Map.of("kind", "info", "fact", Map.of("summary", "El riego empieza a las 7."), "audience", "space_users"),
            "create_work_item", Map.of("title", "Revisar la red", "description", "Está suelta.", "priority", "high",
                    "due_on", "2030-01-01"),
            "send_display_message", Map.of("text", "Hidrátate", "severity", "info", "ttl_s", 120));
    private static final List<String> EFFECTS = List.of(
            "SELECT count(*) FROM notice WHERE space_id = ? AND status = 'published' AND origin = 'assistant'",
            "SELECT count(*) FROM work_item WHERE space_id = ?",
            "SELECT count(*) FROM display_message WHERE space_id = ?",
            "SELECT count(*) FROM command WHERE space_id = ? AND kind = 'display_message'");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ScriptedModelPort model;

    @BeforeEach
    void reset() {
        model.script(null);
    }

    @Test
    @DisplayName("INV-09: aviso, tarea y mensaje de pantalla no tienen efecto al proponerse y confirmarlos produce uno de cada uno")
    void eachActionWaitsForConfirmationAndThenHappensOnce() throws Exception {
        UUID space = spaceWithScreen();
        UUID operator = operator(space);
        String conversation = conversation(operator, space);
        for (String action : ACTIONS.keySet()) {
            propose(operator, conversation, action, ACTIONS.get(action));
        }
        List<UUID> pending = pending(operator);
        assertThat(pending).hasSize(3);
        assertThat(EFFECTS).allSatisfy(sql -> assertThat(count(sql, space)).isZero());

        for (UUID id : pending) {
            MockHttpServletResponse first = confirm(operator, id);
            assertThat(first.getContentAsString()).contains("\"status\":\"confirmed\"");
            assertThat(confirm(operator, id).getContentAsString()).isEqualTo(first.getContentAsString());
        }

        assertThat(EFFECTS).allSatisfy(sql -> assertThat(count(sql, space)).as(sql).isOne());
    }

    @Test
    @DisplayName("INV-05: sin el espacio, confirmar responde 403 sin efecto; create_closure no propone; el 31.º borrador del minuto da 429")
    void withoutAuthorityNothingHappensAndClosureIsNotAcceptedByThisTool() throws Exception {
        UUID space = spaceWithScreen();
        UUID operator = operator(space);
        String conversation = conversation(operator, space);
        propose(operator, conversation, "create_closure",
                Map.of("starts_at", "2030-01-01T17:00:00Z", "ends_at", "2030-01-01T20:00:00Z", "reason", "maintenance"));
        assertThat(pending(operator)).isEmpty();
        for (String action : ACTIONS.keySet()) {
            propose(operator, conversation, action, ACTIONS.get(action));
        }
        List<UUID> pending = pending(operator);
        assertThat(pending).hasSize(3);

        jdbc.sql("DELETE FROM space_assignment WHERE app_user_id = ?").param(operator).update();
        for (UUID id : pending) {
            assertThat(confirm(operator, id).getStatus()).isEqualTo(403);
        }

        assertThat(EFFECTS).allSatisfy(sql -> assertThat(count(sql, space)).as(sql).isZero());
        assertThat(count("SELECT count(*) FROM closure WHERE space_id = ?", space)).isZero();
        assertThat(count("SELECT count(*) FROM ai_proposed_action WHERE app_user_id = ? AND status = 'failed' "
                + "AND failure_code = 'out_of_scope'", operator)).isEqualTo(3);

        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").params(operator, space).update();
        // La ventana es el minuto de reloj: si quedan menos de 20 s, se espera al siguiente para que las 31 escrituras caigan en uno.
        long second = Instant.now().getEpochSecond() % 60;
        if (second > 40) {
            Thread.sleep((61 - second) * 1000);
        }
        for (int i = 0; i < 30; i++) {
            assertThat(draft(space, operator).getStatus()).as("escritura %d", i + 1).isEqualTo(201);
        }
        MockHttpServletResponse limited = draft(space, operator);
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
    }

    private MockHttpServletResponse draft(UUID space, UUID operator) throws Exception {
        return mvc.perform(auth(post("/api/v1/spaces/{s}/assistant/drafts", space), operator).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"info\",\"fact\":{\"summary\":\"Riego\"},\"audience\":\"space_users\"}")).andReturn().getResponse();
    }

    private void propose(UUID user, String conversation, String action, Map<String, Object> params) throws Exception {
        int[] step = {0};
        model.script(request -> ++step[0] == 1
                ? response(new ModelPort.ToolUse("c1", "propose_action", Map.of("action", action, "params", params)),
                        ModelPort.StopReason.TOOL_USE)
                : response(new ModelPort.Text("Listo para que lo revises."), ModelPort.StopReason.END_TURN));
        String stream = mvc.perform(auth(post("/api/v1/assistant/conversations/{c}/messages", conversation), user)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Prepara la acción\"}")).andReturn().getResponse()
                .getContentAsString();
        assertThat(stream).contains("message.done");
    }

    private List<UUID> pending(UUID user) {
        return jdbc.sql("SELECT action_id FROM ai_proposed_action WHERE app_user_id = ? AND status = 'pending'").param(user)
                .query(UUID.class).list();
    }

    private MockHttpServletResponse confirm(UUID user, UUID action) throws Exception {
        return mvc.perform(auth(post("/api/v1/assistant/proposed-actions/{id}/confirm", action), user)).andReturn().getResponse();
    }

    private static ModelPort.ModelResponse response(ModelPort.ContentBlock block, ModelPort.StopReason stop) {
        return new ModelPort.ModelResponse(List.of(block), stop, new ModelPort.Usage(100, 20, 0, 0), "scripted");
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query(Long.class).single();
    }

    private String conversation(UUID user, UUID space) throws Exception {
        String body = mvc.perform(auth(post("/api/v1/assistant/conversations"), user).contentType(MediaType.APPLICATION_JSON)
                .content("{\"space_id\":\"" + space + "\"}")).andReturn().getResponse().getContentAsString();
        return body.replaceAll(".*\"conversation_id\":\"([^\"]+)\".*", "$1");
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, UUID operator) {
        return request.with(authentication(new UsernamePasswordAuthenticationToken(new Actor(operator, "operator"), null,
                List.of(new SimpleGrantedAuthority("ROLE_operator")))))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
    }

    private UUID spaceWithScreen() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 10, CAST('{}' AS jsonb), '#112233', false, 'active')""")
                .param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        UUID node = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version)
                VALUES (:id, :id::text, 'rpi5', false, true, 'active', '1.0.0', 1)""").param("id", node).update();
        jdbc.sql("""
                INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid)
                VALUES (gen_random_uuid(), :n, :s, tstzrange(now() - interval '1 day', NULL))""")
                .param("n", node).param("s", id).update();
        return id;
    }

    private UUID operator(UUID space) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'operator', 'active')""")
                .param("id", id).param("mail", id + "@example.test").update();
        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").params(id, space).update();
        return id;
    }
}
