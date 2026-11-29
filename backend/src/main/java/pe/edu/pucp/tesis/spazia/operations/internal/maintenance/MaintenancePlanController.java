package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.operations.internal.maintenance.MaintenancePlanStore.PlanItem;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Plan de mantenimiento (FE-18, SPEC-024 §2.4): el general es solo de {@code admin} (DLT-017) y el de cada espacio, de operador y
 * administrador, decidido en el servidor (INV-05); 403 por espacio visible fuera de alcance, 404 por espacio invisible o ítem ajeno
 * (DLT-037). Cada cambio se audita en su transacción. La ruta del espacio es un ámbito no nulo; la global, el nulo.
 */
@RestController
class MaintenancePlanController {

    private static final String GENERAL = "/api/v1/maintenance-plan";
    private static final String OF_SPACE = "/api/v1/spaces/{space_id}/maintenance-plan";
    private static final String ITEM = "/{plan_item_id}";
    private static final Set<String> STAFF = Set.of("operator", "admin");

    private final MaintenancePlanStore store;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final AuditTrail audit;
    private final TransactionTemplate tx;

    MaintenancePlanController(MaintenancePlanStore store, SpaceAccessPolicy policy, ProblemFactory problems, AuditTrail audit,
                              TransactionTemplate tx) {
        this.store = store;
        this.policy = policy;
        this.problems = problems;
        this.audit = audit;
        this.tx = tx;
    }

    @GetMapping(GENERAL)
    ResponseEntity<?> listGeneral(HttpServletRequest request) {
        return list(null, request);
    }

    @PostMapping(GENERAL)
    ResponseEntity<?> createGeneral(@RequestBody JsonNode body, HttpServletRequest request) {
        return create(null, body, request);
    }

    @PutMapping(GENERAL + ITEM)
    ResponseEntity<?> updateGeneral(@PathVariable("plan_item_id") UUID id, @RequestBody JsonNode body, HttpServletRequest request) {
        return update(null, id, body, request);
    }

    @DeleteMapping(GENERAL + ITEM)
    ResponseEntity<?> deleteGeneral(@PathVariable("plan_item_id") UUID id, HttpServletRequest request) {
        return delete(null, id, request);
    }

    @GetMapping(OF_SPACE)
    ResponseEntity<?> listOfSpace(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        return list(spaceId, request);
    }

    @PostMapping(OF_SPACE)
    ResponseEntity<?> createOfSpace(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        return create(spaceId, body, request);
    }

    @PutMapping(OF_SPACE + ITEM)
    ResponseEntity<?> updateOfSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("plan_item_id") UUID id,
                                    @RequestBody JsonNode body, HttpServletRequest request) {
        return update(spaceId, id, body, request);
    }

    @DeleteMapping(OF_SPACE + ITEM)
    ResponseEntity<?> deleteOfSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("plan_item_id") UUID id,
                                    HttpServletRequest request) {
        return delete(spaceId, id, request);
    }

    private ResponseEntity<?> list(UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = denied(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return ResponseEntity.ok(Map.of("items", store.list(spaceId).stream().map(MaintenancePlanController::view).toList()));
    }

    private ResponseEntity<?> create(UUID spaceId, JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = denied(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = MaintenancePlanRules.check(body, spaceId);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        PlanItem item = read(UUID.randomUUID(), spaceId, body);
        tx.executeWithoutResult(s -> {
            store.insert(item, actorId());
            record("operations.maintenance_plan.item_created", item, detail(item));
        });
        return ResponseEntity.status(201).body(view(item));
    }

    private ResponseEntity<?> update(UUID spaceId, UUID id, JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = denied(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return tx.execute(s -> {
            if (store.lock(spaceId, id).isEmpty()) {
                return problems.response(request, 404, null);
            }
            List<FieldIssue> issues = MaintenancePlanRules.check(body, spaceId);
            if (!issues.isEmpty()) {
                return problems.response(request, 400, issues);
            }
            PlanItem item = read(id, spaceId, body);
            store.update(item);
            record("operations.maintenance_plan.item_updated", item, detail(item));
            return ResponseEntity.ok(view(item));
        });
    }

    private ResponseEntity<?> delete(UUID spaceId, UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = denied(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return tx.execute(s -> {
            Optional<PlanItem> item = store.lock(spaceId, id);
            if (item.isEmpty()) {
                return problems.response(request, 404, null);
            }
            int detached = store.delete(id);
            record("operations.maintenance_plan.item_deleted", item.get(), Map.of("detached_work_items", detached));
            return ResponseEntity.noContent().build();
        });
    }

    /** Sin espacio, solo {@code admin}; con espacio, la política de acceso decide 403 o 404. */
    private Optional<ResponseEntity<?>> denied(UUID spaceId, HttpServletRequest request) {
        if (spaceId == null) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            boolean admin = auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_admin".equals(a.getAuthority()));
            return admin ? Optional.empty() : Optional.of(problems.response(request, 403, null));
        }
        return switch (policy.check(spaceId, STAFF)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    private void record(String action, PlanItem item, Map<String, Object> detail) {
        audit.user(action, "maintenance_plan_item", item.planItemId(), item.spaceId(), actorId(), detail);
    }

    private static UUID actorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor actor ? actor.userId() : null;
    }

    private static PlanItem read(UUID id, UUID spaceId, JsonNode b) {
        return new PlanItem(id, spaceId, b.get("title").asString(), b.has("description") ? b.get("description").asString() : null,
                b.has("asset") ? b.get("asset").asString() : null, b.get("every_days").asInt(),
                LocalDate.parse(b.get("next_due").asString()), b.get("active").asBoolean(),
                b.has("priority") ? b.get("priority").asString() : "medium",
                b.has("checks") ? b.get("checks").valueStream().map(JsonNode::asString).map(String::strip).toList() : List.of());
    }

    private static Map<String, Object> detail(PlanItem i) {
        return Map.of("every_days", i.everyDays(), "next_due", i.nextDue().toString(), "active", i.active());
    }

    private static Map<String, Object> view(PlanItem i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plan_item_id", i.planItemId());
        m.put("space_id", i.spaceId());
        m.put("title", i.title());
        if (i.description() != null) {
            m.put("description", i.description());
        }
        if (i.asset() != null) {
            m.put("asset", i.asset());
        }
        m.put("every_days", i.everyDays());
        m.put("next_due", i.nextDue().toString());
        m.put("active", i.active());
        m.put("priority", i.priority());
        m.put("checks", i.checks());
        return m;
    }
}
