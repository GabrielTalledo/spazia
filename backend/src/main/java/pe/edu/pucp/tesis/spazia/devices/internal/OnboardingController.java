package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Alta guiada de nodos para el administrador (FE-52, RNF-10): {@code startNodeOnboarding}, {@code getNodeOnboarding} y
 * {@code listNodeOnboardings}. Responde 202 con el certificado firmado; el alta termina con la primera publicación del nodo.
 */
@RestController
class OnboardingController {

    private static final int DEFAULT_LIMIT = 50;

    private final OnboardingService onboardings;
    private final NodeStore nodes;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final AuditTrail audit;
    private final TransactionTemplate transaction;

    OnboardingController(OnboardingService onboardings, NodeStore nodes, NodeAccess access, ProblemFactory problems, AuditTrail audit,
                         TransactionTemplate transaction) {
        this.onboardings = onboardings;
        this.nodes = nodes;
        this.access = access;
        this.problems = problems;
        this.audit = audit;
        this.transaction = transaction;
    }

    @PostMapping("/api/v1/node-onboardings")
    ResponseEntity<?> start(@RequestBody JsonNode body, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        String name = body.path("name").asString("").trim();
        if (name.isEmpty() || name.length() > 80) {
            issues.add(new FieldIssue("name", "El nombre debe tener de 1 a 80 caracteres."));
        }
        String csr = body.path("csr_pem").asString("");
        if (csr.length() < 100 || csr.length() > 8192) {
            issues.add(new FieldIssue("csr_pem", "La solicitud de firma debe tener de 100 a 8192 caracteres."));
        }
        String hardware = body.path("hardware_id").asString(null);
        if (hardware != null && hardware.length() > 64) {
            issues.add(new FieldIssue("hardware_id", "El identificador de hardware admite hasta 64 caracteres."));
        }
        UUID spaceId = null;
        if (!body.path("space_id").isMissingNode() && !body.path("space_id").isNull()) {
            try {
                spaceId = UUID.fromString(body.path("space_id").asString(""));
            } catch (IllegalArgumentException e) {
                issues.add(new FieldIssue("space_id", "El identificador no es válido."));
            }
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        if (spaceId != null && !nodes.spaceExists(spaceId)) {
            return problems.response(request, 404, null);
        }
        if (spaceId != null && nodes.spaceTakenByOther(spaceId, UUID.randomUUID())) {
            return problems.response(request, 409, null);
        }
        Map<String, Object> view = onboardings.start(name, hardware, csr, spaceId);
        UUID onboardingId = (UUID) view.get("node_onboarding_id");
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("node_id", String.valueOf(view.get("node_id")));
        detail.put("status", view.get("status"));
        UUID audited = spaceId;
        transaction.executeWithoutResult(
                s -> audit.user("node.onboarding", "node_onboarding", onboardingId, audited, caller.userId(), detail));
        return ResponseEntity.accepted().body(view);
    }

    @GetMapping("/api/v1/node-onboardings/{node_onboarding_id}")
    ResponseEntity<?> get(@PathVariable("node_onboarding_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return onboardings.view(id).<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> problems.response(request, 404, null));
    }

    @GetMapping("/api/v1/node-onboardings")
    ResponseEntity<?> list(@RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño de página va de 1 a 100.")));
        }
        Cursor before;
        try {
            before = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<Map<String, Object>> rows = onboardings.list(before, size + 1);
        boolean more = rows.size() > size;
        List<Map<String, Object>> page = more ? rows.subList(0, size) : rows;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page);
        Map<String, Object> last = more ? page.get(size - 1) : null;
        out.put("next_cursor", last == null ? null
                : new Cursor(java.time.Instant.parse((String) last.get("started_at")), (UUID) last.get("node_onboarding_id")).encode());
        return ResponseEntity.ok(out);
    }
}
