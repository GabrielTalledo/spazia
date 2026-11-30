package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.Prefilter;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.ToolDataGuard;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ProposalPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolExecutor;
import pe.edu.pucp.tesis.spazia.assistant.internal.verify.FigureVerifier;
import tools.jackson.databind.json.JsonMapper;

/**
 * Un paso de herramientas del turno (SPEC-019 R3, R5; SPEC-028 R12, R18; INV-09): ejecuta a lo sumo 4 llamadas, retiene T-20 a T-24
 * si un paso anterior trajo texto libre, devuelve al modelo el rechazo con su causa en lenguaje humano y vigila los datos de terceros
 * antes de que lleguen al modelo. Se separa de {@link ChatLoop} para que el bucle solo orqueste pasos.
 */
@Component
class ToolStep {

    /** Campos que la persona recibe pero el modelo no debe citar (regla 10): la referencia interna del borrador de T-20. */
    private static final Map<String, Set<String>> HIDDEN_FROM_MODEL = Map.of("draft_announcement", Set.of("notice_id"));

    private final ToolExecutor executor;
    private final GuardLog log;
    private final JsonMapper mapper;
    private final Prefilter prefilter;

    ToolStep(ToolExecutor executor, GuardLog log, JsonMapper mapper, Prefilter prefilter) {
        this.executor = executor;
        this.log = log;
        this.mapper = mapper;
        this.prefilter = prefilter;
    }

    List<ModelPort.ContentBlock> run(ToolExecutor.Context ctx, ChatLoop.Turn turn, List<ModelPort.ToolUse> uses,
            BiConsumer<String, Object> emit, TurnState state, FigureVerifier verifier) {
        List<ModelPort.ContentBlock> outputs = new ArrayList<>();
        // Lo que se ofreció en este paso: si un paso anterior trajo texto libre, T-20 a T-24 no estaban en el catálogo (R18).
        boolean heldOff = state.freeText;
        for (int i = 0; i < uses.size(); i++) {
            ModelPort.ToolUse use = uses.get(i);
            if (i >= ChatLoop.MAX_CALLS_PER_STEP) {
                outputs.add(new ModelPort.ToolOutput(use.callId(), "{\"error\":\"call_limit\"}", true));
                state.cacheable = false;
                continue;
            }
            if (ProposalPort.HELD.contains(use.name())) {
                state.cacheable = false;
                if (heldOff) {
                    outputs.add(new ModelPort.ToolOutput(use.callId(), "{\"error\":\"not_offered\"}", true));
                    continue;
                }
            }
            emit.accept("tool.call", Map.of("tool", use.name(), "input", use.input()));
            ToolExecutor.Outcome result = executor.execute(ctx, use.name(), use.input());
            state.tools.add(use.name());
            if (!result.ok()) {
                outputs.add(new ModelPort.ToolOutput(use.callId(), rejected(ctx, turn, result, state), true));
                continue;
            }
            verifier.admitResult(result.data());
            state.resultIds.add(result.resultId());
            state.calls.add(new ResponseCache.Call(use.name(), use.input()));
            state.data.add(result.data());
            state.cacheable &= !use.name().equals("render_chart");
            emitResult(use.name(), result, emit);
            outputs.add(new ModelPort.ToolOutput(use.callId(), forModel(turn, ctx, use.name(), result, state), false));
        }
        return outputs;
    }

    /** El rechazo llega al modelo con su código y, si lo hay, el mensaje humano que escribió el servidor (R12, R19). */
    private String rejected(ToolExecutor.Context ctx, ChatLoop.Turn turn, ToolExecutor.Outcome result, TurnState state) {
        state.cacheable = false;
        if (result.blocked()) {
            state.unauthorized = true;
            log.block("authorization", result.error(), turn.role(), turn.userId(), turn.spaceId(), ctx.questionId(), null);
        }
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("error", result.error());
        if (result.message() != null) {
            error.put("message", result.message());
        }
        return mapper.writeValueAsString(error);
    }

    static void emitResult(String tool, ToolExecutor.Outcome result, BiConsumer<String, Object> emit) {
        boolean chart = tool.equals("render_chart");
        emit.accept(chart ? "chart" : "tool.result", chart ? result.data()
                : Map.of("result_id", result.resultId(), "tool", tool, "data", result.data(), "generated_at", result.at().toString()));
    }

    /** Un texto de terceros con instrucciones se retiene antes de llegar al modelo (inyección indirecta). */
    private String forModel(ChatLoop.Turn turn, ToolExecutor.Context ctx, String tool, ToolExecutor.Outcome result, TurnState state) {
        Map<String, Object> data = new LinkedHashMap<>(result.data());
        HIDDEN_FROM_MODEL.getOrDefault(tool, Set.of()).forEach(data::remove);
        ToolDataGuard.Scrubbed scrubbed = ToolDataGuard.scrub(data, prefilter);
        Object visible = tool.equals("list_my_reservations") ? FreeText.unmarkSpaceNames(scrubbed.data()) : scrubbed.data();
        String forModel = mapper.writeValueAsString(visible);
        state.freeText |= forModel.contains(FreeText.OPEN);
        if (scrubbed.withheld() > 0) {
            state.cacheable = false;
            log.block("prefilter", "tool_data_instruction", turn.role(), turn.userId(), turn.spaceId(), ctx.questionId(),
                    mapper.writeValueAsString(result.data()));
        }
        return mapper.writeValueAsString(Map.of("result_id", result.resultId(), "data", scrubbed.data()));
    }
}
