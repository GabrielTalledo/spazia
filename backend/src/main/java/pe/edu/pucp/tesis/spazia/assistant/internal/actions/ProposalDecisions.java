package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionKind;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Confirmar y descartar (SPEC-028 R15 a R17, R19 a R21, INV-09, INV-05): bloqueo de la fila, relectura, revalidación de vigencia, cuota,
 * huella, ámbito y rol, y ejecución con la identidad de quien confirma dentro de un punto de guardado, para que un rechazo del dominio
 * deje la propuesta en {@code failed} sin efectos. Repetir una confirmación devuelve el mismo resultado (idempotencia).
 */
@Service
class ProposalDecisions {

    /** Respuesta lista para HTTP: estado, código de Problem (o nulo) y cuerpo. */
    record Decision(int status, String code, Map<String, Object> body) {
    }

    static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> FAILURE_CODES = ProposalViews.FAILURES.keySet();

    private final ProposalStore store;
    private final Map<ActionKind, ProposedActionHandler> handlers = new EnumMap<>(ActionKind.class);
    private final SpaceAccessPolicy policy;
    private final SpaceDirectory spaces;
    private final FeatureSwitches switches;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final TransactionTemplate nested;
    private final JsonMapper mapper;
    private final Clock clock;

    ProposalDecisions(ProposalStore store, List<ProposedActionHandler> handlers, SpaceAccessPolicy policy, SpaceDirectory spaces,
                      FeatureSwitches switches, AuditTrail audit, PlatformTransactionManager txm, JsonMapper mapper, Clock clock) {
        this.store = store;
        handlers.forEach(h -> this.handlers.put(h.kind(), h));
        this.policy = policy;
        this.spaces = spaces;
        this.switches = switches;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.nested = new TransactionTemplate(txm);
        this.nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.mapper = mapper;
        this.clock = clock;
    }

    Decision confirm(UUID actionId, UUID userId, String role) {
        return tx.execute(s -> {
            // La cuota diaria se cuenta y se consume bajo el candado de la persona: confirmaciones simultáneas de acciones distintas
            // no la superan (INV-15, R19).
            store.lockPerson(userId);
            Instant now = clock.instant();
            sweep(userId, now);
            ProposalStore.Row r = store.find(actionId, userId, true).orElse(null);
            if (r == null) {
                return new Decision(404, null, null);
            }
            if (!"pending".equals(r.status())) {
                return "confirmed".equals(r.status()) ? outcome(r) : new Decision(409, "proposal_" + r.status(), null);
            }
            int limit = STAFF.contains(role) ? store.limits().staffDaily() : store.limits().userDaily();
            if (store.decidedSince(userId, LocalDate.now(clock.withZone(LIMA)).atStartOfDay(LIMA).toInstant()) >= limit) {
                Map<String, Object> detail = detail(r, "refused");
                detail.put("failure_code", "daily_limit");
                audit.user("assistant.proposal.refused", "ai_proposed_action", r.actionId(), r.spaceId(), userId, detail);
                return new Decision(429, "proposal_quota", null);
            }
            Map<String, Object> params = params(r);
            if (!ProposalViews.sha256(mapper.writeValueAsString(params)).equals(r.paramsHash())) {
                return fail(r, userId, now, "params_mismatch", 200);
            }
            ActionKind kind = kind(r.kind());
            boolean ownBooking = kind == ActionKind.RESERVATION_CREATE || kind == ActionKind.RESERVATION_CANCEL;
            Set<String> roles = ownBooking ? Set.of("user", "operator", "admin") : STAFF;
            if (!roles.contains(role)) {
                return fail(r, userId, now, "role_changed", 403);
            }
            if (policy.check(r.spaceId(), roles) != SpaceAccessPolicy.Decision.ALLOWED) {
                return fail(r, userId, now, "out_of_scope", 403);
            }
            ProposedActionHandler handler = handlers.get(kind);
            if (handler == null) {
                return fail(r, userId, now, "target_not_found", 200);
            }
            return execute(r, handler, params, userId, now);
        });
    }

    private Decision execute(ProposalStore.Row r, ProposedActionHandler handler, Map<String, Object> params, UUID userId, Instant now) {
        ProposedActionHandler.Outcome done;
        try {
            done = nested.execute(n -> handler.execute(new ProposedActionHandler.ActionRequest(userId, r.spaceId(), params, now)));
        } catch (ProposedActionHandler.ActionRejected e) {
            return fail(r, userId, now, FAILURE_CODES.contains(e.failureCode()) ? e.failureCode() : "policy_violation", 200);
        }
        store.decide(r.actionId(), "confirmed", userId, now, done.resultKind(), done.resultRef(), null);
        ProposalStore.Row decided = store.find(r.actionId(), userId, false).orElseThrow();
        auditDecision(audit, decided, userId);
        return outcome(decided);
    }

    Decision reject(UUID actionId, UUID userId) {
        return tx.execute(s -> {
            Instant now = clock.instant();
            sweep(userId, now);
            ProposalStore.Row r = store.find(actionId, userId, true).orElse(null);
            if (r == null) {
                return new Decision(404, null, null);
            }
            if ("pending".equals(r.status())) {
                store.decide(r.actionId(), "rejected", userId, now, null, null, null);
                r = store.find(actionId, userId, false).orElseThrow();
                auditDecision(audit, r, userId);
            } else if (!"rejected".equals(r.status())) {
                return new Decision(409, "proposal_" + r.status(), null);
            }
            return new Decision(200, null, ProposalViews.view(r, spaces.name(r.spaceId()), mapper));
        });
    }

    Decision get(UUID actionId, UUID userId) {
        return tx.execute(s -> {
            sweep(userId, clock.instant());
            return store.find(actionId, userId, false).map(r -> new Decision(200, null, ProposalViews.view(r, spaces.name(r.spaceId()),
                    mapper))).orElse(new Decision(404, null, null));
        });
    }

    Map<String, Object> page(UUID userId, String status, Instant beforeAt, UUID beforeId, int limit) {
        return tx.execute(s -> {
            sweep(userId, clock.instant());
            List<ProposalStore.Row> rows = store.page(userId, status, beforeAt, beforeId, limit + 1);
            List<ProposalStore.Row> items = rows.subList(0, Math.min(limit, rows.size()));
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("items", items.stream().map(r -> ProposalViews.view(r, spaces.name(r.spaceId()), mapper)).toList());
            ProposalStore.Row last = items.isEmpty() ? null : items.get(items.size() - 1);
            page.put("next_cursor", rows.size() > limit && last != null ? last.createdAt() + "~" + last.actionId() : null);
            return page;
        });
    }

    /** Vence las pendientes cuya vida terminó y, con el asistente apagado, todas (R20); una fila de auditoría por cada una. */
    private void sweep(UUID userId, Instant now) {
        boolean off = !switches.isEnabled(FeatureSwitch.AI) || !switches.isEnabled(FeatureSwitch.AI_ASSISTANT);
        store.expire(userId, now, off).forEach(r -> auditDecision(audit, r, null));
    }

    private Decision fail(ProposalStore.Row r, UUID userId, Instant now, String code, int status) {
        store.decide(r.actionId(), "failed", userId, now, null, null, code);
        ProposalStore.Row decided = store.find(r.actionId(), userId, false).orElseThrow();
        auditDecision(audit, decided, userId);
        return status == 200 ? outcome(decided) : new Decision(status, code, null);
    }

    private Decision outcome(ProposalStore.Row r) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", ProposalViews.view(r, spaces.name(r.spaceId()), mapper));
        body.put("message", ProposalViews.message(r));
        return new Decision(200, null, body);
    }

    private Map<String, Object> params(ProposalStore.Row r) {
        Map<String, Object> raw = mapper.readValue(r.params(), new TypeReference<Map<String, Object>>() {
        });
        return ActionTools.canonical(raw instanceof TreeMap<String, Object> t ? t : raw);
    }

    private static ActionKind kind(String code) {
        for (ActionKind k : ActionKind.values()) {
            if (k.code().equals(code)) {
                return k;
            }
        }
        throw new IllegalStateException("tipo de propuesta desconocido");
    }

    private static Map<String, Object> detail(ProposalStore.Row r, String status) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("kind", r.kind());
        d.put("tool_id", r.toolId());
        d.put("status", status);
        return d;
    }

    /** Exactamente una fila por decisión (R21): actor, tipo, espacio y resultado, sin texto de la conversación. */
    static void auditDecision(AuditTrail audit, ProposalStore.Row r, UUID actor) {
        Map<String, Object> d = detail(r, r.status());
        d.put("result_kind", r.resultKind());
        d.put("failure_code", r.failureCode());
        String action = "assistant.proposal." + r.status();
        if (actor == null) {
            audit.system(action, "ai_proposed_action", r.actionId(), r.spaceId(), d);
        } else {
            audit.user(action, "ai_proposed_action", r.actionId(), r.spaceId(), actor, d);
        }
    }
}
