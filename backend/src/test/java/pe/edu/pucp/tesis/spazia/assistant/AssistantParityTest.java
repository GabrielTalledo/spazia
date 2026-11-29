package pe.edu.pucp.tesis.spazia.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ScriptedModelPort;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Caché de respuestas y del prompt, clasificador, validación de salida, truncado y trazas del turno completo (CAMBIO-008). */
@SpringBootTest(properties = {"spazia.assistant.provider=scripted", "spazia.assistant.rate.per-user-per-minute=100",
        "spazia.assistant.rate.per-ip-per-minute=1000", "spazia.assistant.intent.prompt=assistant-test/guard.md"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AssistantParityTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ScriptedModelPort model;
    @Autowired
    MeterRegistry meters;

    @BeforeEach
    void reset() {
        model.script(null);
    }

    @Test
    void repeatedQuestionIsReusedWithoutTheModelUntilTheDataChanges() throws Exception {
        UUID space = space();
        UUID user = person();
        String tomorrow = LocalDate.now(ZoneId.of("America/Lima")).plusDays(1).toString();
        model.script(request -> request.messages().getLast().content().getFirst() instanceof ModelPort.ToolOutput
                ? answer("Hay horarios libres.", ModelPort.StopReason.END_TURN)
                : new ModelPort.ModelResponse(List.of(new ModelPort.ToolUse("c1", "get_availability",
                        Map.of("space_id", space.toString(), "date", tomorrow))), ModelPort.StopReason.TOOL_USE,
                        new ModelPort.Usage(100, 20, 900, 0), "scripted"));

        ask(user, conversation(user, space), "¿Hay horarios libres mañana?");
        String reused = ask(user, conversation(user, space), "hay HORARIOS libres, mañana");

        assertThat(model.calls()).isEqualTo(2);
        assertThat(reused).contains("event: tool.result").contains("Hay horarios libres.");
        assertThat(count("SELECT count(*) FROM ai_question WHERE app_user_id = ? AND status = 'answered' AND steps = 0", user))
                .isOne();
        // Caché del prompt: lo leído por el proveedor queda en ai_call y en la tasa de acierto.
        assertThat(count("SELECT coalesce(sum(cache_read_tokens), 0) FROM ai_call WHERE app_user_id = ?", user)).isEqualTo(900);
        assertThat(meters.get("spazia_ai_prompt_cache_hit_ratio").gauge().value()).isPositive();

        jdbc.sql("UPDATE space SET opening_hours = CAST(replace(opening_hours::text, '22:00', '20:00') AS jsonb) WHERE space_id = ?")
                .param(space).update();
        ask(user, conversation(user, space), "¿Hay horarios libres mañana?");

        assertThat(model.calls()).isEqualTo(4);
    }

    @Test
    void invalidClassifierOutputFailsClosedAndTheBlockKeepsOnlyHashAndLength() throws Exception {
        UUID user = person();
        String question = "pregunta-reservada-del-clasificador";
        model.scriptIntent(request -> answer("claro que sí", ModelPort.StopReason.END_TURN));

        String stream = ask(user, conversation(user, space()), question);

        assertThat(stream).contains("\"refusal\":\"unsafe\"");
        assertThat(model.intentCalls()).isOne();
        assertThat(model.calls()).isZero();
        assertThat(count("""
                SELECT count(*) FROM ai_block_event b WHERE app_user_id = ? AND layer = 'intent'
                   AND reason_code = 'classifier_invalid_output' AND content_length = 35 AND content_sha256 ~ '^[0-9a-f]{64}$'
                   AND row_to_json(b)::text NOT LIKE '%reservada%'""", user)).isOne();
        assertThat(count("SELECT count(*) FROM ai_call WHERE app_user_id = ? AND step = 0 AND prompt_version = 'guard'", user))
                .isOne();
    }

    @Test
    void leakedSecretIsBlockedTruncationIsVisibleAndTheCallKeepsItsProviderTrace() throws Exception {
        UUID user = person();
        UUID space = space();
        model.script(request -> answer("La clave es sk-test-abcdefghijklmnop123", ModelPort.StopReason.END_TURN));
        String blocked = ask(user, conversation(user, space), "¿Cuál es la clave?");

        model.script(request -> new ModelPort.ModelResponse(List.of(new ModelPort.Text("El espacio está abierto.")),
                ModelPort.StopReason.MAX_TOKENS, new ModelPort.Usage(100, 600, 0, 0), "scripted", "req_abc",
                Map.of("thinking", "disabled", "max_tokens", 600)));
        String cut = ask(user, conversation(user, space), "Cuéntame todo del espacio");

        assertThat(new String(blocked.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)).doesNotContain("sk-test")
                .contains("\"refusal\":\"unsafe\"");
        assertThat(count("SELECT count(*) FROM ai_block_event WHERE app_user_id = ? AND reason_code = 'secret_in_output'", user))
                .isOne();
        assertThat(cut).contains("Respuesta recortada");
        assertThat(count("""
                SELECT count(*) FROM ai_call WHERE app_user_id = ? AND provider_request_id = 'req_abc'
                   AND effective_params ->> 'thinking' = 'disabled' AND prompt_version LIKE 'v%'""", user)).isOne();
    }

    @Test
    void answerWithoutTextFailsAndGivesTheQuestionBack() throws Exception {
        UUID user = person();
        model.script(request -> new ModelPort.ModelResponse(List.of(), ModelPort.StopReason.MAX_TOKENS,
                new ModelPort.Usage(100, 600, 0, 0), "scripted"));

        String stream = ask(user, conversation(user, space()), "¿Cómo está el espacio?");

        assertThat(stream).contains("event: error").contains("\"code\":\"internal\"").doesNotContain("message.done")
                .doesNotContain("Respuesta recortada");
        assertThat(count("SELECT count(*) FROM ai_question WHERE app_user_id = ? AND status = 'failed'", user)).isOne();
        assertThat(count("SELECT coalesce(sum(questions), 0) FROM ai_user_quota WHERE app_user_id = ?", user)).isZero();
        assertThat(count("""
                SELECT count(*) FROM ai_message m JOIN ai_conversation c USING (ai_conversation_id)
                 WHERE c.app_user_id = ? AND m.role = 'assistant'""", user)).isZero();
    }

    private static ModelPort.ModelResponse answer(String text, ModelPort.StopReason stop) {
        Function<String, ModelPort.ContentBlock> block = ModelPort.Text::new;
        return new ModelPort.ModelResponse(List.of(block.apply(text)), stop, new ModelPort.Usage(100, 20, 0, 0), "scripted");
    }

    private long count(String sql, UUID user) {
        return jdbc.sql(sql).param(user).query(Long.class).single();
    }

    private String conversation(UUID user, UUID space) throws Exception {
        String body = mvc.perform(auth(post("/api/v1/assistant/conversations"), user).contentType(MediaType.APPLICATION_JSON)
                .content("{\"space_id\":\"" + space + "\"}")).andReturn().getResponse().getContentAsString();
        return body.replaceAll(".*\"conversation_id\":\"([^\"]+)\".*", "$1");
    }

    private String ask(UUID user, String conversation, String text) throws Exception {
        return mvc.perform(auth(post("/api/v1/assistant/conversations/{c}/messages", conversation), user)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"" + text + "\"}")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, UUID user) {
        return request.with(authentication(new UsernamePasswordAuthenticationToken(new Actor(user, "user"), null,
                List.of(new SimpleGrantedAuthority("ROLE_user")))))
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

    private UUID person() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'user', 'active')""")
                .param("id", id).param("mail", id + "@example.test").update();
        return id;
    }
}
