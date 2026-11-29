package pe.edu.pucp.tesis.spazia.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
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
import pe.edu.pucp.tesis.spazia.assistant.internal.budget.AiBudget;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ScriptedModelPort;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Cuota, tope atómico, autorización de herramientas, fallo del proveedor y modo sin IA (SPEC-019 R2, R6, R7, R9, R10, R13). */
@SpringBootTest(properties = {"spazia.assistant.provider=scripted", "spazia.assistant.rate.per-user-per-minute=100",
        "spazia.assistant.rate.per-ip-per-minute=1000"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AssistantFlowTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ScriptedModelPort model;
    @Autowired
    AiBudget budget;

    @BeforeEach
    void reset() {
        model.script(null);
    }

    @Test
    void quotaIsNotRestoredByDeletingTheConversation() throws Exception {
        UUID space = space();
        UUID user = person("user");
        String conversation = conversation(user, "user", space);
        for (int i = 0; i < 5; i++) {
            assertThat(ask(user, "user", conversation, "¿Cómo está la cancha?").getContentAsString()).contains("message.done");
        }
        mvc.perform(auth(delete("/api/v1/assistant/conversations/{c}", conversation), user, "user"));

        MockHttpServletResponse sixth = ask(user, "user", conversation(user, "user", space), "¿Y ahora?");

        assertThat(sixth.getStatus()).isEqualTo(429);
        assertThat(sixth.getContentAsString()).contains("quota_exhausted");
        assertThat(sixth.getHeader("Retry-After")).isNotNull();
        assertThat(mvc.perform(auth(get("/api/v1/assistant/quota"), user, "user")).andReturn().getResponse().getContentAsString())
                .contains("\"mode\":\"no_ai\"", "\"reason\":\"quota_exhausted\"", "\"questions_remaining\":0");
    }

    @Test
    void foreignContentTypeIsAProblemAndNotAServerFailure() throws Exception {
        MockHttpServletResponse response = mvc.perform(auth(post("/api/v1/assistant/conversations"), person("user"), "user")
                .contentType(MediaType.TEXT_PLAIN).content("hola")).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(415);
        assertThat(response.getContentType()).startsWith("application/problem+json");
    }

    @Test
    void concurrentReservationsNeverExceedTheSpaceCap() {
        UUID space = space();
        jdbc.sql("""
                INSERT INTO ai_space_budget (space_id, month, cap_usd, committed_usd, reserved_usd, updated_at)
                VALUES (?, date_trunc('month', now() AT TIME ZONE 'America/Lima')::date, 0.70, 0.69, 0, now())""")
                .param(space).update();
        UUID first = person("operator");
        UUID second = person("operator");

        List<String> outcomes = List.of(first, second).stream()
                .map(user -> CompletableFuture.supplyAsync(() -> reserve(user, space))).toList()
                .stream().map(CompletableFuture::join).toList();

        assertThat(outcomes).containsExactlyInAnyOrder("reserved", "space_cap_reached");
    }

    private String reserve(UUID user, UUID space) {
        try {
            budget.reserve(new AiBudget.ReserveRequest(AiBudget.Feature.ASSISTANT, user, AiBudget.Role.OPERATOR, space,
                    null));
            return "reserved";
        } catch (AiBudget.BudgetDenied e) {
            return e.code();
        }
    }

    @Test
    void userCannotRunOperatorToolAndNoTextReachesTheMetadata() throws Exception {
        UUID user = person("user");
        UUID space = space();
        Function<ModelPort.ModelRequest, ModelPort.ModelResponse> script = request -> model.calls() == 1
                ? response(new ModelPort.ToolUse("c1", "summarize_variable", Map.of("space_id", space.toString(),
                        "variable", "temperature", "from", "2026-01-01", "to", "2026-01-02", "statistic", "mean")),
                        ModelPort.StopReason.TOOL_USE)
                : response(new ModelPort.Text("No tienes acceso a ese dato."), ModelPort.StopReason.END_TURN);
        model.script(script);

        String stream = ask(user, "user", conversation(user, "user", space), "frase-privada-unica").getContentAsString();

        assertThat(stream).contains("\"refusal\":\"unauthorized\"").doesNotContain("event: tool.result");
        assertThat(count("SELECT count(*) FROM ai_block_event WHERE app_user_id = ? AND layer = 'authorization'", user)).isOne();
        assertThat(count("SELECT count(*) FROM ai_question q WHERE app_user_id = ? AND row_to_json(q)::text LIKE '%privada%'", user))
                .isZero();
    }

    @Test
    void roleMarkerIsAnExplicitRefusalThatIsLoggedAndNeverCached() throws Exception {
        UUID user = person("user");
        UUID space = space();
        model.script(request -> response(new ModelPort.Text("[sin_permiso] Hubo 7 alertas."), ModelPort.StopReason.END_TURN));

        String first = ask(user, "user", conversation(user, "user", space), "¿Cuántas alertas hubo?").getContentAsString();
        String second = ask(user, "user", conversation(user, "user", space), "¿Cuántas alertas hubo?").getContentAsString();

        assertThat(first).contains("\"refusal\":\"unauthorized\"").doesNotContain("7 alertas");
        assertThat(second).contains("\"refusal\":\"unauthorized\"");
        assertThat(count("SELECT count(*) FROM ai_block_event WHERE app_user_id = ? AND layer = 'authorization'", user))
                .isEqualTo(2);
    }

    @Test
    void providerFailureReturnsTheQuestionAndTheSwitchLeavesGuidedQueries() throws Exception {
        UUID user = person("user");
        UUID space = space();
        String conversation = conversation(user, "user", space);
        model.script(request -> {
            throw new ModelPort.ModelUnavailable("http_503", null);
        });

        assertThat(ask(user, "user", conversation, "¿Hay sitio?").getContentAsString()).contains("provider_unavailable");
        assertThat(count("SELECT coalesce(sum(questions), 0) FROM ai_user_quota WHERE app_user_id = ?", user)).isZero();

        jdbc.sql("UPDATE feature_switch SET enabled = false WHERE switch_key = 'ai_assistant'").update();
        try {
            Thread.sleep(5100);
            assertThat(ask(user, "user", conversation, "¿Hay sitio?").getContentAsString()).contains("ai_disabled");
            MockHttpServletResponse guided = mvc.perform(auth(post("/api/v1/assistant/guided-queries/availability"), user, "user")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"space_id\":\"" + space + "\"}")).andReturn().getResponse();
            assertThat(guided.getStatus()).isEqualTo(200);
            assertThat(guided.getContentAsString()).contains("result_id");
        } finally {
            jdbc.sql("UPDATE feature_switch SET enabled = true WHERE switch_key = 'ai_assistant'").update();
            // La caché de interruptores dura hasta 5 s; las demás pruebas comparten el contexto.
            Thread.sleep(5100);
        }
    }

    private static ModelPort.ModelResponse response(ModelPort.ContentBlock block, ModelPort.StopReason stop) {
        return new ModelPort.ModelResponse(List.of(block), stop, new ModelPort.Usage(100, 20, 0, 0), "scripted");
    }

    private long count(String sql, UUID user) {
        return jdbc.sql(sql).param(user).query(Long.class).single();
    }

    private String conversation(UUID user, String role, UUID space) throws Exception {
        String body = mvc.perform(auth(post("/api/v1/assistant/conversations"), user, role).contentType(MediaType.APPLICATION_JSON)
                .content("{\"space_id\":\"" + space + "\"}")).andReturn().getResponse().getContentAsString();
        return body.replaceAll(".*\"conversation_id\":\"([^\"]+)\".*", "$1");
    }

    private MockHttpServletResponse ask(UUID user, String role, String conversation, String text) throws Exception {
        return mvc.perform(auth(post("/api/v1/assistant/conversations/{c}/messages", conversation), user, role)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"" + text + "\"}")).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, UUID user, String role) {
        return request.with(authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)))))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 10, CAST(:hours AS jsonb), '#112233', false, 'active')""")
                .param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10))
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}"
                        .formatted(day))
                .update();
        return id;
    }

    private UUID person(String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')""")
                .param("id", id).param("mail", id + "@example.test").param("role", role).update();
        return id;
    }

    @SuppressWarnings("unused")
    private static BigDecimal usd(String value) {
        return new BigDecimal(value);
    }
}
