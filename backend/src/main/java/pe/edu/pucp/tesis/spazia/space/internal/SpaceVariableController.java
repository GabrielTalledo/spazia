package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * FE-82 (SPEC-006 R17): {@code listSpaceVariables} y {@code setSpaceVariable}. Autoriza por espacio en el servidor con
 * {@link SpaceAccessPolicy} y los {@code x-roles} del contrato (DLT-037); los umbrales se validan contra el rango del catálogo.
 */
@RestController
class SpaceVariableController {

    private static final Set<String> READ_ROLES = Set.of("user", "operator", "admin");
    private static final Set<String> WRITE_ROLES = Set.of("admin");

    private final SpaceVariableStore store;
    private final SpaceAccessPolicy access;
    private final ProblemFactory problems;

    SpaceVariableController(SpaceVariableStore store, SpaceAccessPolicy access, ProblemFactory problems) {
        this.store = store;
        this.access = access;
        this.problems = problems;
    }

    @GetMapping("/api/v1/spaces/{space_id}/variables")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = authorize(spaceId, READ_ROLES, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return ResponseEntity.ok(store.list(spaceId).stream().map(SpaceVariableController::view).toList());
    }

    @PutMapping("/api/v1/spaces/{space_id}/variables/{variable_code}")
    @Transactional
    ResponseEntity<?> set(@PathVariable("space_id") UUID spaceId, @PathVariable("variable_code") String code,
                          @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = authorize(spaceId, WRITE_ROLES, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<SpaceVariableStore.Row> found = store.find(spaceId, code);
        if (found.isEmpty()) {
            return problems.response(request, 404, null);
        }
        SpaceVariableStore.Row row = found.get();
        List<FieldIssue> issues = validate(body, row);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        JsonNode thresholds = body.get("thresholds");
        store.save(spaceId, row.variableId(), body.get("enabled").asBoolean(),
                thresholds == null || thresholds.isNull() ? row.thresholds() : thresholds);
        return ResponseEntity.ok(view(store.find(spaceId, code).orElseThrow()));
    }

    private Optional<ResponseEntity<?>> authorize(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        if (!store.spaceExists(spaceId)) {
            return Optional.of(problems.response(request, 404, null));
        }
        return switch (access.check(spaceId, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    /** Cuerpo {@code SpaceVariable}: el código coincide con la ruta, {@code enabled} es booleano y cada umbral cae en el rango válido. */
    static List<FieldIssue> validate(JsonNode body, SpaceVariableStore.Row row) {
        List<FieldIssue> issues = new ArrayList<>();
        if (body == null || !body.isObject()) {
            issues.add(new FieldIssue("body", "El cuerpo debe ser un objeto."));
            return issues;
        }
        if (!body.path("code").isString() || !row.code().equals(body.get("code").asString())) {
            issues.add(new FieldIssue("code", "El código debe coincidir con la variable de la ruta."));
        }
        if (!body.path("enabled").isBoolean()) {
            issues.add(new FieldIssue("enabled", "Indica si la variable queda habilitada."));
        }
        JsonNode thresholds = body.get("thresholds");
        if (thresholds == null || thresholds.isNull()) {
            return issues;
        }
        if (!thresholds.isObject()) {
            issues.add(new FieldIssue("thresholds", "Los umbrales deben ser un objeto."));
            return issues;
        }
        for (Map.Entry<String, JsonNode> e : thresholds.properties()) {
            JsonNode v = e.getValue();
            if (!v.isNull() && (!v.isNumber() || v.asDouble() < row.validMin() || v.asDouble() > row.validMax())) {
                issues.add(new FieldIssue("thresholds." + e.getKey(),
                        "El umbral debe ser un número entre " + fmt(row.validMin()) + " y " + fmt(row.validMax()) + "."));
            }
        }
        return issues;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static Map<String, Object> view(SpaceVariableStore.Row r) {
        return Map.of("code", r.code(), "unit", r.unit(), "enabled", r.enabled(), "precision", r.precision(),
                "thresholds", r.thresholds(), "categories", r.categories());
    }
}
