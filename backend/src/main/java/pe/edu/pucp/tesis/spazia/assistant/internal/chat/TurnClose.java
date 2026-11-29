package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.budget.AiBudget;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolCatalog;

/** Cierre de un turno: guarda la respuesta, liquida la reserva, deja los metadatos y emite el último evento (SPEC-019 R10, R13). */
@Component
class TurnClose {

    /** Respuesta ya verificada, con su rechazo y la capa que la tocó (nulos si no aplica). */
    record Answer(String text, String refusal, String layer, int omitted) {
    }

    private final ConversationStore conversations;
    private final AiBudget budget;
    private final ToolCatalog catalog;
    private final JdbcClient jdbc;
    private final MeterRegistry meters;
    private final Clock clock;

    TurnClose(ConversationStore conversations, AiBudget budget, ToolCatalog catalog, JdbcClient jdbc, MeterRegistry meters,
            Clock clock) {
        this.conversations = conversations;
        this.budget = budget;
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.meters = meters;
        this.clock = clock;
    }

    Instant now() {
        return clock.instant();
    }

    void answered(ChatLoop.Turn turn, TurnState state, Answer answer, BiConsumer<String, Object> emit, Instant started) {
        UUID messageId = conversations.addMessage(turn.conversationId(), "assistant", answer.text(), clock.instant());
        budget.confirm(turn.reservation().questionId(), state.cost);
        close(turn, state, answer.refusal() == null ? "answered" : "refused", answer, started);
        emit.accept("message.delta", Map.of("text", answer.text()));
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("message_id", messageId.toString());
        done.put("result_ids", state.resultIds);
        done.put("refusal", answer.refusal());
        done.put("omitted_figures", answer.omitted());
        done.put("questions_remaining", turn.reservation().questionsRemaining());
        emit.accept("message.done", done);
    }

    void fail(ChatLoop.Turn turn, TurnState state, Instant started, BiConsumer<String, Object> emit, String code) {
        // La pregunta se devuelve solo si la respuesta no llegó a facturar tokens (R10).
        fail(turn, state, started, emit, code, !state.billed);
    }

    /** Sin texto no hay respuesta: la pregunta se devuelve aunque haya tokens facturados, cuyo costo sí se contabiliza. */
    void withoutText(ChatLoop.Turn turn, TurnState state, Instant started, BiConsumer<String, Object> emit,
            ModelPort.ModelResponse response) {
        LoggerFactory.getLogger(TurnClose.class).warn("Respuesta del asistente sin texto: parada {}, {} tokens de salida",
                response.stopReason(), response.usage().outputTokens());
        fail(turn, state, started, emit, "internal", true);
    }

    private void fail(ChatLoop.Turn turn, TurnState state, Instant started, BiConsumer<String, Object> emit, String code,
            boolean refund) {
        budget.release(turn.reservation().questionId(), state.cost, refund);
        close(turn, state, "failed", new Answer("", null, null, 0), started);
        emit.accept("error", Map.of("type", "about:blank", "title", "El asistente no pudo responder. Inténtalo más tarde.",
                "status", 503, "code", code, "correlation_id", turn.reservation().questionId().toString()));
    }

    private void close(ChatLoop.Turn turn, TurnState state, String status, Answer answer, Instant started) {
        jdbc.sql("""
                        UPDATE ai_question SET status = ?, steps = ?, tool_calls = ?, tools = string_to_array(?, ','),
                               omitted_figures = ?, block_layer = ?, refusal = ?, latency_ms = ?, model = ?, prompt_version = ?
                        WHERE ai_question_id = ?""")
                .param(status).param(Math.min(state.steps, ChatLoop.MAX_STEPS)).param(Math.min(state.tools.size(), 12))
                .param(String.join(",", state.tools.stream().filter(t -> catalog.byName(t).isPresent()).toList()))
                .param(answer.omitted()).param(new SqlParameterValue(Types.VARCHAR, answer.layer()))
                .param(new SqlParameterValue(Types.VARCHAR, answer.refusal()))
                .param((int) Duration.between(started, clock.instant()).toMillis())
                .param(new SqlParameterValue(Types.VARCHAR, state.model)).param(state.promptVersion)
                .param(turn.reservation().questionId()).update();
        conversations.touch(turn.conversationId(), turn.spaceId(), state.tokens);
        meters.counter("spazia_ai_questions_total", "feature", "assistant", "role", turn.role(), "status", status).increment();
    }
}
