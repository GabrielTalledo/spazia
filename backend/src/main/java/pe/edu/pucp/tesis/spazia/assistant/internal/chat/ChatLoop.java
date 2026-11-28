package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.budget.AiBudget;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelGateway;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.settings.AiSettingsStore;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolCatalog;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolExecutor;
import pe.edu.pucp.tesis.spazia.assistant.internal.verify.FigureVerifier;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bucle del asistente: a lo sumo 3 pasos con 4 llamadas a herramientas cada uno, barreras de intención y salida, costo por llamada y
 * solo metadatos en los registros (FE-74, INV-09, INV-15, SPEC-019 R1, R3, R5, R10 a R13).
 */
@Component
class ChatLoop {

    static final int MAX_STEPS = 3;
    static final int MAX_CALLS_PER_STEP = 4;
    private static final String OUT_OF_SCOPE = "Solo puedo ayudarte con los espacios de la plataforma: condiciones, disponibilidad, "
            + "reservas y eventos.";
    private static final String UNSAFE = "No puedo ayudarte con esa petición.";

    /** Datos de la pregunta ya autorizada y con la reserva hecha. */
    record Turn(UUID userId, String role, UUID spaceId, UUID conversationId, AiBudget.Reservation reservation, String question,
            List<Map<String, Object>> history) {
    }

    private static final class State {
        final List<String> tools = new ArrayList<>();
        final List<String> resultIds = new ArrayList<>();
        BigDecimal cost = BigDecimal.ZERO;
        int steps;
        int tokens;
        boolean billed;
        boolean unauthorized;
        String model;
    }

    private final ModelGateway gateway;
    private final ToolExecutor executor;
    private final ToolCatalog catalog;
    private final AiBudget budget;
    private final AiSettingsStore settings;
    private final ConversationStore conversations;
    private final GuardLog log;
    private final JdbcClient jdbc;
    private final JsonMapper mapper;
    private final MeterRegistry meters;
    private final Clock clock;
    private final boolean cachePrefix;
    private final double[] prices;
    private final String systemPrompt;

    ChatLoop(ModelGateway gateway, ToolExecutor executor, ToolCatalog catalog, AiBudget budget, AiSettingsStore settings,
            ConversationStore conversations, GuardLog log, JdbcClient jdbc, JsonMapper mapper, MeterRegistry meters, Clock clock,
            @Value("${spazia.assistant.prompt-cache:true}") boolean cachePrefix,
            @Value("${spazia.assistant.pricing.input-per-mtok:0.10}") double input,
            @Value("${spazia.assistant.pricing.output-per-mtok:0.50}") double output,
            @Value("${spazia.assistant.pricing.cache-read-per-mtok:0.01}") double cacheRead,
            @Value("${spazia.assistant.pricing.cache-write-per-mtok:0.125}") double cacheWrite) {
        this.gateway = gateway;
        this.executor = executor;
        this.catalog = catalog;
        this.budget = budget;
        this.settings = settings;
        this.conversations = conversations;
        this.log = log;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.meters = meters;
        this.clock = clock;
        this.cachePrefix = cachePrefix;
        this.prices = new double[] {input, output, cacheRead, cacheWrite};
        try {
            systemPrompt = new ClassPathResource("assistant/prompts/system.v1.md").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void run(Turn turn, BiConsumer<String, Object> emit) {
        Instant started = clock.instant();
        State state = new State();
        emit.accept("message.delta", Map.of("text", ""));
        try {
            answer(turn, emit, state, started);
        } catch (ModelPort.ModelUnavailable e) {
            fail(turn, state, started, emit, "provider_unavailable");
        } catch (TurnLimit e) {
            fail(turn, state, started, emit, "turn_limit_reached");
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(ChatLoop.class).warn("Falló un turno del asistente: {}", e.getClass().getSimpleName());
            fail(turn, state, started, emit, "internal");
        }
    }

    private static final class TurnLimit extends RuntimeException {
    }

    private void answer(Turn turn, BiConsumer<String, Object> emit, State state, Instant started) {
        AiSettingsStore.AiSettings limits = settings.get();
        FigureVerifier verifier = new FigureVerifier(turn.question(), started);
        List<ModelPort.ModelMessage> messages = history(turn);
        String context = "Fecha y hora de Lima: "
                + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(FigureVerifier.LIMA).format(started)
                + ". Espacio seleccionado: " + turn.spaceId() + ".\n";
        messages.add(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER,
                List.of(new ModelPort.Text(context + FreeText.mask(turn.question())))));
        ToolExecutor.Context ctx = new ToolExecutor.Context(turn.userId(), turn.role(), turn.conversationId(),
                turn.reservation().questionId());
        while (state.steps < MAX_STEPS) {
            // Estimación de 4 caracteres por token para el límite de entrada (R11).
            if (mapper.writeValueAsString(messages).length() / 4 > limits.maxInputTokens()) {
                throw new TurnLimit();
            }
            ModelPort.ModelResponse response = call(turn, state, new ModelPort.ModelRequest(systemPrompt,
                    catalog.definitions(turn.role()), List.copyOf(messages), limits.maxOutputTokens(), cachePrefix));
            List<ModelPort.ToolUse> uses = response.content().stream().filter(ModelPort.ToolUse.class::isInstance)
                    .map(ModelPort.ToolUse.class::cast).toList();
            if (response.stopReason() != ModelPort.StopReason.TOOL_USE || uses.isEmpty()) {
                finish(turn, emit, state, verifier, text(response), response.stopReason(), started);
                return;
            }
            messages.add(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.ASSISTANT, response.content()));
            messages.add(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER, runTools(ctx, turn, uses, emit, state, verifier)));
        }
        throw new TurnLimit();
    }

    private List<ModelPort.ContentBlock> runTools(ToolExecutor.Context ctx, Turn turn, List<ModelPort.ToolUse> uses,
            BiConsumer<String, Object> emit, State state, FigureVerifier verifier) {
        List<ModelPort.ContentBlock> outputs = new ArrayList<>();
        for (int i = 0; i < uses.size(); i++) {
            ModelPort.ToolUse use = uses.get(i);
            if (i >= MAX_CALLS_PER_STEP) {
                outputs.add(new ModelPort.ToolOutput(use.callId(), "{\"error\":\"call_limit\"}", true));
                continue;
            }
            emit.accept("tool.call", Map.of("tool", use.name(), "input", use.input()));
            ToolExecutor.Outcome result = executor.execute(ctx, use.name(), use.input());
            state.tools.add(use.name());
            if (!result.ok()) {
                if (result.blocked()) {
                    state.unauthorized = true;
                    log.block("authorization", result.error(), turn.role(), turn.userId(), turn.spaceId(), ctx.questionId());
                }
                outputs.add(new ModelPort.ToolOutput(use.callId(), mapper.writeValueAsString(Map.of("error", result.error())), true));
                continue;
            }
            verifier.admitResult(result.data());
            state.resultIds.add(result.resultId());
            emit.accept(use.name().equals("render_chart") ? "chart" : "tool.result", use.name().equals("render_chart") ? result.data()
                    : Map.of("result_id", result.resultId(), "tool", use.name(), "data", result.data(),
                            "generated_at", result.at().toString()));
            outputs.add(new ModelPort.ToolOutput(use.callId(),
                    mapper.writeValueAsString(Map.of("result_id", result.resultId(), "data", result.data())), false));
        }
        return outputs;
    }

    private ModelPort.ModelResponse call(Turn turn, State state, ModelPort.ModelRequest request) {
        state.steps++;
        Instant start = clock.instant();
        try {
            ModelPort.ModelResponse response = gateway.complete(request);
            ModelPort.Usage u = response.usage();
            BigDecimal cost = BigDecimal.valueOf((u.inputTokens() * prices[0] + u.outputTokens() * prices[1]
                    + u.cacheReadTokens() * prices[2] + u.cacheWriteTokens() * prices[3]) / 1_000_000).setScale(6, RoundingMode.UP);
            state.cost = state.cost.add(cost);
            state.billed = state.billed || u.inputTokens() + u.outputTokens() > 0;
            state.tokens += u.inputTokens() + u.outputTokens() + u.cacheReadTokens() + u.cacheWriteTokens();
            state.model = response.model();
            record(turn, state, "succeeded", u, cost, start, null);
            return response;
        } catch (ModelPort.ModelUnavailable e) {
            record(turn, state, "failed", new ModelPort.Usage(0, 0, 0, 0), BigDecimal.ZERO, start, e.getMessage());
            throw e;
        }
    }

    private void record(Turn turn, State state, String status, ModelPort.Usage u, BigDecimal cost, Instant start, String error) {
        long latency = Duration.between(start, clock.instant()).toMillis();
        jdbc.sql("""
                        INSERT INTO ai_call (ai_call_id, app_user_id, space_id, ai_conversation_id, ts, status, model, reserved_cost_usd,
                                             cost_usd, tokens_in, tokens_out, latency_ms, ai_question_id, feature, step,
                                             cache_read_tokens, cache_write_tokens, prompt_version, error_code)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, 'assistant', ?, ?, ?, 'v1', ?)""")
                .param(UUID.randomUUID()).param(turn.userId()).param(turn.spaceId()).param(turn.conversationId())
                .param(Timestamp.from(start)).param(status).param(state.model == null ? "unknown" : state.model).param(cost)
                .param(u.inputTokens()).param(u.outputTokens()).param((int) latency).param(turn.reservation().questionId())
                .param(state.steps).param(u.cacheReadTokens()).param(u.cacheWriteTokens()).param(new org.springframework.jdbc.core.SqlParameterValue(Types.VARCHAR, error)).update();
        meters.timer("spazia_ai_latency_seconds").record(Duration.ofMillis(latency));
        meters.counter("spazia_ai_cost_usd_total", "feature", "assistant").increment(cost.doubleValue());
    }

    private static String text(ModelPort.ModelResponse response) {
        StringBuilder out = new StringBuilder();
        response.content().forEach(b -> {
            if (b instanceof ModelPort.Text t) {
                out.append(t.text());
            }
        });
        return out.toString();
    }

    private void finish(Turn turn, BiConsumer<String, Object> emit, State state, FigureVerifier verifier, String raw,
            ModelPort.StopReason stop, Instant started) {
        String refusal = null;
        String layer = null;
        FigureVerifier.Result verified;
        if (raw.contains("[fuera_de_alcance]") || raw.contains("[no_seguro]") || stop == ModelPort.StopReason.REFUSAL) {
            refusal = raw.contains("[fuera_de_alcance]") ? "out_of_scope" : "unsafe";
            layer = "intent";
            verified = new FigureVerifier.Result(refusal.equals("unsafe") ? UNSAFE : OUT_OF_SCOPE, 0);
        } else {
            String clean = FreeText.mask(raw.replace(FreeText.OPEN, "").replace(FreeText.CLOSE, ""));
            if (!clean.equals(raw)) {
                log.block("output", "personal_data_or_markup", turn.role(), turn.userId(), turn.spaceId(),
                        turn.reservation().questionId());
            }
            verified = verifier.verify(clean);
            if (verified.omitted() > 0) {
                layer = "output";
            }
            refusal = state.unauthorized && state.resultIds.isEmpty() ? "unauthorized" : null;
        }
        if (layer != null) {
            log.block(layer, refusal == null ? "unverified_figure" : refusal, turn.role(), turn.userId(), turn.spaceId(),
                    turn.reservation().questionId());
        }
        UUID messageId = conversations.addMessage(turn.conversationId(), "assistant", verified.text(), clock.instant());
        budget.confirm(turn.reservation().questionId(), state.cost);
        close(turn, state, refusal == null ? "answered" : "refused", verified.omitted(), layer, refusal, started);
        emit.accept("message.delta", Map.of("text", verified.text()));
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("message_id", messageId.toString());
        done.put("result_ids", state.resultIds);
        done.put("refusal", refusal);
        done.put("omitted_figures", verified.omitted());
        done.put("questions_remaining", turn.reservation().questionsRemaining());
        emit.accept("message.done", done);
    }

    private void fail(Turn turn, State state, Instant started, BiConsumer<String, Object> emit, String code) {
        // La pregunta se devuelve solo si no hubo tokens facturados (R10).
        budget.release(turn.reservation().questionId(), state.cost, !state.billed);
        close(turn, state, "failed", 0, null, null, started);
        emit.accept("error", Map.of("type", "about:blank", "title", "El asistente no pudo responder. Inténtalo más tarde.",
                "status", 503, "code", code, "correlation_id", turn.reservation().questionId().toString()));
    }

    private void close(Turn turn, State state, String status, int omitted, String layer, String refusal, Instant started) {
        jdbc.sql("""
                        UPDATE ai_question SET status = ?, steps = ?, tool_calls = ?, tools = string_to_array(?, ','),
                               omitted_figures = ?, block_layer = ?, refusal = ?, latency_ms = ?, model = ?
                        WHERE ai_question_id = ?""")
                .param(status).param(Math.min(state.steps, MAX_STEPS)).param(state.tools.size())
                .param(String.join(",", state.tools.stream().filter(t -> catalog.byName(t).isPresent()).toList()))
                .param(omitted).param(new org.springframework.jdbc.core.SqlParameterValue(Types.VARCHAR, layer)).param(new org.springframework.jdbc.core.SqlParameterValue(Types.VARCHAR, refusal))
                .param((int) Duration.between(started, clock.instant()).toMillis()).param(new org.springframework.jdbc.core.SqlParameterValue(Types.VARCHAR, state.model))
                .param(turn.reservation().questionId()).update();
        conversations.touch(turn.conversationId(), turn.spaceId(), state.tokens);
        meters.counter("spazia_ai_questions_total", "feature", "assistant", "role", turn.role(), "status", status).increment();
    }

    private List<ModelPort.ModelMessage> history(Turn turn) {
        List<ModelPort.ModelMessage> out = new ArrayList<>();
        List<Map<String, Object>> recent = turn.history().subList(Math.max(0, turn.history().size() - 6), turn.history().size());
        recent.forEach(m -> out.add(new ModelPort.ModelMessage("user".equals(m.get("role")) ? ModelPort.ModelMessage.Role.USER
                : ModelPort.ModelMessage.Role.ASSISTANT, List.of(new ModelPort.Text(FreeText.mask((String) m.get("content")))))));
        return out;
    }
}
