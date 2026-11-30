package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionKind;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ProposalPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.SchemaCheck;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolCatalog;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolExecutor;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proponer sin ejecutar (T-21 a T-24, SPEC-028 R11 a R14, R19, INV-09, INV-05): revalida rol y espacio, pide la validación previa sin
 * efecto al manejador, aplica la cuota de pendientes y deja la propuesta en {@code pending}. Nada se ejecuta hasta que la persona
 * confirma en la interfaz; el modelo no tiene herramienta para confirmar. Cada rechazo lleva su causa en lenguaje humano (R12).
 */
@Service
class ProposalService implements ProposalPort {

    /** Por debajo del límite de 4096 bytes de {@code ai_proposed_action.params}, medido como lo mide su CHECK. */
    static final int MAX_PARAMS_BYTES = 3900;
    private static final Map<String, String> MESSAGES = Map.of(
            "unauthorized", "Tu rol no permite proponer esta acción.",
            "invalid_input", "Los datos de la propuesta no son válidos o son demasiado extensos.",
            "out_of_scope", "No tienes acceso a ese espacio.",
            "ai_disabled", "El asistente está desactivado en este momento; la acción no se puede proponer.",
            "use_propose_space_closure", "Para cerrar el espacio se usa la propuesta de cierre del espacio.",
            "action_unavailable", "Esa acción no está disponible.");

    private final ActionTools tools;
    private final ProposalStore store;
    private final Map<ActionKind, ProposedActionHandler> handlers = new EnumMap<>(ActionKind.class);
    private final SpaceAccessPolicy policy;
    private final SpaceDirectory spaces;
    private final FeatureSwitches switches;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final JsonMapper mapper;
    private final Clock clock;

    ProposalService(ActionTools tools, ProposalStore store, List<ProposedActionHandler> handlers, SpaceAccessPolicy policy,
                    SpaceDirectory spaces, FeatureSwitches switches, AuditTrail audit, TransactionTemplate tx, JsonMapper mapper,
                    Clock clock) {
        this.tools = tools;
        this.store = store;
        handlers.forEach(h -> this.handlers.put(h.kind(), h));
        this.policy = policy;
        this.spaces = spaces;
        this.switches = switches;
        this.audit = audit;
        this.tx = tx;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public boolean handles(String toolName) {
        return tools.byName(toolName).isPresent();
    }

    @Override
    public List<ModelPort.ToolDefinition> definitions(String role) {
        return tools.definitions(role);
    }

    @Override
    public Result propose(ToolExecutor.Context ctx, String toolName, Map<String, Object> modelInput) {
        ToolCatalog.Tool tool = tools.byName(toolName).orElseThrow();
        if (!tool.roles().contains(ctx.role())) {
            return error("unauthorized", true);
        }
        Map<String, Object> input = new LinkedHashMap<>(modelInput);
        if (!input.containsKey("space_id") && ctx.spaceId() != null) {
            input.put("space_id", ctx.spaceId().toString());
        }
        // El esquema del modelo no exige el espacio: sin el suyo ni el del turno no hay propuesta.
        if (!input.containsKey("space_id") || !SchemaCheck.valid(tool.inputSchema(), input) || ctx.conversationId() == null) {
            return error("invalid_input", false);
        }
        UUID space = UUID.fromString((String) input.get("space_id"));
        if (policy.check(space, tool.roles()) != SpaceAccessPolicy.Decision.ALLOWED) {
            return error("out_of_scope", true);
        }
        if (!switches.isEnabled(FeatureSwitch.AI) || !switches.isEnabled(FeatureSwitch.AI_ASSISTANT)) {
            return error("ai_disabled", false);
        }
        ActionTools.Plan plan;
        try {
            plan = tools.plan(tool, input, spaces.timezone(space));
        } catch (ActionTools.Deprecated e) {
            return error(e.getMessage(), false);
        } catch (RuntimeException e) {
            return error("invalid_input", false);
        }
        ProposedActionHandler handler = handlers.get(plan.kind());
        if (handler == null) {
            return error("action_unavailable", false);
        }
        return tx.execute(s -> create(ctx, space, plan, handler));
    }

    /** Cuota y alta serializadas por persona (INV-15, R19): dos propuestas simultáneas no superan el máximo de pendientes. */
    private Result create(ToolExecutor.Context ctx, UUID space, ActionTools.Plan plan, ProposedActionHandler handler) {
        store.lockPerson(ctx.userId());
        Instant now = clock.instant();
        ProposalStore.Limits limits = store.limits();
        store.expire(ctx.userId(), now, false).forEach(r -> ProposalDecisions.auditDecision(audit, r, null));
        if (store.pending(ctx.userId()) >= limits.maxPending()) {
            refused(ctx, space, plan, "pending_limit");
            return new Result(null, "pending_limit", "Ya tienes " + limits.maxPending()
                    + " propuestas pendientes; confirma o descarta alguna antes de pedir otra.", false, null);
        }
        String params = mapper.writeValueAsString(plan.params());
        if (store.jsonbBytes(params) > MAX_PARAMS_BYTES) {
            refused(ctx, space, plan, "invalid_input");
            return error("invalid_input", false);
        }
        ProposedActionHandler.Preview preview;
        try {
            preview = handler.preview(new ProposedActionHandler.ActionRequest(ctx.userId(), space, plan.params(), now));
        } catch (ProposedActionHandler.ActionRejected e) {
            refused(ctx, space, plan, e.failureCode());
            return new Result(null, e.failureCode(), e.getMessage(), false, null);
        }
        Map<String, Object> summary = ProposalViews.summary(plan.kind(), spaces.name(space), plan.params(), preview);
        UUID id = UUID.randomUUID();
        Instant expires = now.plus(Duration.ofMinutes(limits.ttlMinutes()));
        store.insert(id, ctx.userId(), ctx.conversationId(), space, plan.toolId(), plan.kind().code(), params,
                ProposalViews.sha256(params), mapper.writeValueAsString(summary), now, expires);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending_action_id", id.toString());
        out.put("type", plan.kind().code());
        out.put("kind", plan.kind().code());
        out.put("params", plan.params());
        out.put("status", "pending_confirmation");
        out.put("expires_at", expires.toString());
        out.put("summary", summary);
        return new Result(out, null, null, false, space);
    }

    /** Una propuesta rechazada al pedirla deja su fila de auditoría, sin texto de la conversación (R19, R21). */
    private void refused(ToolExecutor.Context ctx, UUID space, ActionTools.Plan plan, String code) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("kind", plan.kind().code());
        detail.put("status", "refused");
        detail.put("failure_code", code);
        audit.user("assistant.proposal.refused", "ai_conversation", ctx.conversationId(), space, ctx.userId(), detail);
    }

    private static Result error(String code, boolean blocked) {
        return new Result(null, code, MESSAGES.get(code), blocked, null);
    }
}
