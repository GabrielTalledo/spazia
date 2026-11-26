package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * FE-104 (DLT-035): {@code setSpaceBoundary} guarda el polígono del espacio sin autointersección, sube {@code boundary_version} en 1
 * y deja la geometría anterior en la auditoría. Con {@code expected_version} vencida responde 409.
 */
@RestController
class BoundaryController {

    private static final Set<String> STAFF = Set.of("operator", "admin");

    private final SpaceStore store;
    private final SpaceCaller caller;
    private final ProblemFactory problems;
    private final AuditTrail audit;

    BoundaryController(SpaceStore store, SpaceCaller caller, ProblemFactory problems, AuditTrail audit) {
        this.store = store;
        this.caller = caller;
        this.problems = problems;
        this.audit = audit;
    }

    @PutMapping("/api/v1/spaces/{space_id}/boundary")
    @Transactional
    ResponseEntity<?> set(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (body == null || !body.path("boundary_geojson").isObject() || !body.path("expected_version").isInt()
                || body.get("expected_version").asInt() < 0) {
            return problems.response(request, 400, List.of(new FieldIssue("body",
                    "Envía el polígono (boundary_geojson) y la versión que viste (expected_version).")));
        }
        Polygons.Parsed parsed = Polygons.parse(body.get("boundary_geojson"));
        if (!parsed.ok()) {
            return problems.response(request, 422,
                    List.of(new FieldIssue("boundary_geojson", SpaceController.boundaryMessage(parsed))));
        }
        SpaceStore.Row old = store.find(spaceId).orElseThrow();
        int expected = body.get("expected_version").asInt();
        if (!store.replaceBoundary(spaceId, body.get("boundary_geojson"), expected)) {
            return problems.response(request, 409, List.of(new FieldIssue("expected_version",
                    "El polígono cambió mientras lo editabas; recarga y vuelve a intentar.")));
        }
        Map<String, Object> detail = new HashMap<>();
        detail.put("previous_version", old.boundaryVersion());
        detail.put("previous_geometry", old.boundary() == null ? null : old.boundary().toString());
        audit.user("space.boundary", "space", spaceId, spaceId, caller.userId(), detail);
        return ResponseEntity.ok(SpaceController.view(store.find(spaceId).orElseThrow()));
    }
}
