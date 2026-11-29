package pe.edu.pucp.tesis.spazia.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ScriptedModelPort;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/**
 * Salvaguardas de las propuestas (SPEC-028 R12, R19; INV-09, INV-15): el tope de 3900 B rechaza sin pendiente y el modelo recibe la
 * causa en lenguaje humano; la 6.ª confirmación diaria de una persona usuaria da 429; si la confirmación revierte, no queda efecto.
 */
@SpringBootTest(properties = {"spazia.assistant.provider=scripted", "spazia.assistant.rate.per-user-per-minute=100",
        "spazia.assistant.rate.per-ip-per-minute=1000"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ProposalSafeguardsTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ScriptedModelPort model;
    @MockitoSpyBean
    AuditTrail audit;

    @BeforeEach
    void reset() {
        model.script(null);
    }

    @Test
    @DisplayName("R12, R19: params de más de 3900 B → sin pendiente, invalid_input y el modelo recibe el mensaje humano")
    void oversizedParamsAreRefusedAndTheModelGetsTheReason() throws Exception {
        UUID space = space(true);
        UUID operator = person("operator", space);
        String conversation = conversation(operator, "operator", space);
        String description = "é".repeat(2000);
        AtomicReference<String> toModel = new AtomicReference<>();
        int[] step = {0};
        model.script(request -> {
            if (++step[0] == 1) {
                return response(new ModelPort.ToolUse("c1", "propose_action", Map.of("action", "create_work_item", "params",
                        Map.of("title", "Revisar la red", "description", description, "priority", "high"))), ModelPort.StopReason.TOOL_USE);
            }
            toModel.set(request.messages().getLast().content().toString());
            return response(new ModelPort.Text("No se pudo."), ModelPort.StopReason.END_TURN);
        });
        mvc.perform(auth(post("/api/v1/assistant/conversations/{c}/messages", conversation), operator, "operator")
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Crea la tarea\"}")).andReturn().getResponse()
                .getContentAsString();

        assertThat(count("SELECT count(*) FROM ai_proposed_action WHERE app_user_id = ?", operator)).isZero();
        assertThat(count("SELECT count(*) FROM audit_log WHERE actor_id = ? AND action = 'assistant.proposal.refused' "
                + "AND detail->>'failure_code' = 'invalid_input'", operator)).isOne();
        assertThat(toModel.get()).contains("\"error\":\"invalid_input\"", "\"message\":\"Los datos de la propuesta");
    }

    @Test
    @DisplayName("R19, INV-15: con 5 decisiones hoy, la 6.ª confirmación de una persona usuaria responde 429 y sigue pendiente")
    void sixthDailyConfirmationOfAUserIsRefused() throws Exception {
        UUID space = space(false);
        UUID user = person("user", null);
        UUID conversation = UUID.fromString(conversation(user, "user", space));
        for (int i = 0; i < 5; i++) {
            proposal(user, conversation, space, "failed");
        }
        UUID pending = proposal(user, conversation, space, "pending");

        MockHttpServletResponse sixth = mvc.perform(auth(post("/api/v1/assistant/proposed-actions/{id}/confirm", pending), user, "user"))
                .andReturn().getResponse();

        assertThat(sixth.getStatus()).isEqualTo(429);
        assertThat(jdbc.sql("SELECT status FROM ai_proposed_action WHERE action_id = ?").param(pending).query(String.class).single())
                .isEqualTo("pending");
    }

    @Test
    @DisplayName("INV-09: si la transacción de confirmar revierte, no queda mensaje de pantalla ni orden al nodo")
    void aRolledBackConfirmationLeavesNoEffect() throws Exception {
        UUID space = space(true);
        UUID operator = person("operator", space);
        String conversation = conversation(operator, "operator", space);
        int[] step = {0};
        model.script(request -> ++step[0] == 1
                ? response(new ModelPort.ToolUse("c1", "propose_action", Map.of("action", "send_display_message", "params",
                        Map.of("text", "Hidrátate", "severity", "info", "ttl_s", 120))), ModelPort.StopReason.TOOL_USE)
                : response(new ModelPort.Text("Listo para que lo revises."), ModelPort.StopReason.END_TURN));
        mvc.perform(auth(post("/api/v1/assistant/conversations/{c}/messages", conversation), operator, "operator")
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Avisa en la pantalla\"}")).andReturn();
        UUID pending = jdbc.sql("SELECT action_id FROM ai_proposed_action WHERE app_user_id = ? AND status = 'pending'")
                .param(operator).query(UUID.class).single();
        // Falla forzada después del efecto (Mockito; el rol de la base no crea triggers): auditar la confirmación de esta persona lanza dentro de la misma transacción.
        doThrow(new IllegalStateException("forzada")).when(audit).user(eq("assistant.proposal.confirmed"), any(), any(), any(),
                eq(operator), any());

        MockHttpServletResponse confirm = mvc.perform(auth(post("/api/v1/assistant/proposed-actions/{id}/confirm", pending),
                operator, "operator")).andReturn().getResponse();

        assertThat(confirm.getStatus()).isEqualTo(500);
        assertThat(count("SELECT count(*) FROM display_message WHERE space_id = ?", space)).isZero();
        assertThat(count("SELECT count(*) FROM command WHERE space_id = ?", space)).isZero();
        assertThat(jdbc.sql("SELECT status FROM ai_proposed_action WHERE action_id = ?").param(pending).query(String.class).single())
                .isEqualTo("pending");
    }

    private UUID proposal(UUID user, UUID conversation, UUID space, String status) {
        UUID id = UUID.randomUUID();
        boolean failed = "failed".equals(status);
        jdbc.sql("""
                INSERT INTO ai_proposed_action (action_id, app_user_id, ai_conversation_id, space_id, tool_id, kind, status, params,
                                                params_hash, summary, expires_at, decided_by, decided_at, failure_code)
                VALUES (?, ?, ?, ?, 'T-22', 'reservation_create', ?, CAST('{}' AS jsonb), repeat('a', 64), CAST('{}' AS jsonb),
                        now() + interval '1 hour', ?, ?, ?)""")
                .params(id, user, conversation, space, status, failed ? user : null, failed ? Timestamp.from(Instant.now()) : null,
                        failed ? "slot_taken" : null).update();
        return id;
    }

    private static ModelPort.ModelResponse response(ModelPort.ContentBlock block, ModelPort.StopReason stop) {
        return new ModelPort.ModelResponse(List.of(block), stop, new ModelPort.Usage(100, 20, 0, 0), "scripted");
    }

    private long count(String sql, UUID id) {
        return jdbc.sql(sql).param(id).query(Long.class).single();
    }

    private String conversation(UUID user, String role, UUID space) throws Exception {
        String body = mvc.perform(auth(post("/api/v1/assistant/conversations"), user, role).contentType(MediaType.APPLICATION_JSON)
                .content("{\"space_id\":\"" + space + "\"}")).andReturn().getResponse().getContentAsString();
        return body.replaceAll(".*\"conversation_id\":\"([^\"]+)\".*", "$1");
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, UUID user, String role) {
        return request.with(authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))))).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
    }

    private UUID space(boolean screen) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 10, CAST('{}' AS jsonb), '#112233', false, 'active')""")
                .param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        if (screen) {
            UUID node = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version)
                    VALUES (:id, :id::text, 'rpi5', false, true, 'active', '1.0.0', 1)""").param("id", node).update();
            jdbc.sql("""
                    INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid)
                    VALUES (gen_random_uuid(), :n, :s, tstzrange(now() - interval '1 day', NULL))""")
                    .param("n", node).param("s", id).update();
        }
        return id;
    }

    private UUID person(String role, UUID space) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')""")
                .param("id", id).param("mail", id + "@example.test").param("role", role).update();
        if (space != null) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").params(id, space).update();
        }
        return id;
    }
}
