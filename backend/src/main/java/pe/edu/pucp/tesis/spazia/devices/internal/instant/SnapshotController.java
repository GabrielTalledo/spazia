package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.InstantView;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de la vista instantánea (FE-103, DLT-017, DLT-037, INV-14): {@code captureSnapshot} (admin, ruta global),
 * {@code captureSpaceNodeSnapshot} (operator en sus espacios y admin; {@code purpose = config} solo admin) y {@code getSnapshotQuota}.
 * La imagen sale con {@code Cache-Control: no-store} y no se guarda.
 */
@RestController
class SnapshotController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> VIEW_REASONS = Set.of("verify_occupancy", "verify_incident", "maintenance");

    private final InstantView view;
    private final SnapshotQuota quota;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;

    SnapshotController(InstantView view, SnapshotQuota quota, SpaceAccessPolicy policy, ProblemFactory problems, JdbcClient jdbc) {
        this.view = view;
        this.quota = quota;
        this.policy = policy;
        this.problems = problems;
        this.jdbc = jdbc;
    }

    @PostMapping("/api/v1/nodes/{node_id}/snapshots")
    ResponseEntity<?> capture(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = actor();
        if (actor == null || !"admin".equals(actor.role())) {
            return problems.response(request, actor == null ? 401 : 403, null);
        }
        Optional<UUID> space = currentSpace(nodeId);
        if (space.isEmpty()) {
            return problems.response(request, 404, null);
        }
        return run(actor, space.get(), nodeId, body, request);
    }

    @PostMapping("/api/v1/spaces/{space_id}/nodes/{node_id}/snapshots")
    ResponseEntity<?> captureInSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("node_id") UUID nodeId,
                                     @RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = actor();
        Optional<ResponseEntity<?>> denied = checkSpace(actor, spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!currentSpace(nodeId).filter(spaceId::equals).isPresent()) {
            return problems.response(request, 404, null);
        }
        return run(actor, spaceId, nodeId, body, request);
    }

    @GetMapping("/api/v1/spaces/{space_id}/snapshots/quota")
    ResponseEntity<?> quota(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Actor actor = actor();
        Optional<ResponseEntity<?>> denied = checkSpace(actor, spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        SnapshotQuota.Usage u = quota.usage(actor.userId(), spaceId, Instant.now());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hour_used", u.hourUsed());
        out.put("hour_limit", u.hourLimit());
        out.put("day_used", u.dayUsed());
        out.put("day_limit", u.dayLimit());
        out.put("resets_at", u.resetsAt().toString());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
    }

    private ResponseEntity<?> run(Actor actor, UUID spaceId, UUID nodeId, JsonNode body, HttpServletRequest request) {
        String purpose = body.path("purpose").asString("");
        String reason = body.path("reason").asString("");
        int width = body.path("max_width_px").isMissingNode() ? 320 : body.path("max_width_px").asInt(0);
        List<FieldIssue> issues = validate(purpose, reason, width, body.path("max_width_px"));
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        if ("config".equals(purpose) && !"admin".equals(actor.role())) {
            return problems.response(request, 403, null);
        }
        try {
            InstantView.Snapshot snapshot = view.capture(actor.userId(), spaceId, nodeId, purpose, reason, width);
            return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                    .header("Pragma", "no-cache").body(snapshot.jpeg());
        } catch (InstantView.SnapshotQuotaExceededException e) {
            return ResponseEntity.status(429).contentType(MediaType.APPLICATION_PROBLEM_JSON).header("Retry-After", Long.toString(e.retryAfter().toSeconds()))
                    .body(problems.build(request, 429, List.of(new FieldIssue("quota",
                            "Alcanzaste el límite de vistas instantáneas en este espacio; vuelve a intentarlo más tarde."))));
        } catch (InstantView.SnapshotNotOperationalException e) {
            return problems.response(request, 409, List.of(new FieldIssue("node_id", e.getMessage())));
        } catch (InstantView.SnapshotTimeoutException e) {
            return problems.response(request, 504, List.of(new FieldIssue("node_id", e.getMessage())));
        }
    }

    private static List<FieldIssue> validate(String purpose, String reason, int width, JsonNode rawWidth) {
        List<FieldIssue> issues = new ArrayList<>();
        if (!Set.of("view", "config").contains(purpose)) {
            issues.add(new FieldIssue("purpose", "Indica si la vista es para verificar el espacio o para configurar zonas."));
        } else if ("config".equals(purpose) ? !"zone_setup".equals(reason) : !VIEW_REASONS.contains(reason)) {
            issues.add(new FieldIssue("reason", "Elige un motivo de la lista que corresponda al propósito de la vista."));
        }
        if (!rawWidth.isMissingNode() && (!rawWidth.isInt() || width < 160 || width > 320)) {
            issues.add(new FieldIssue("max_width_px", "El ancho de la imagen debe estar entre 160 y 320 píxeles."));
        }
        return issues;
    }

    private Optional<ResponseEntity<?>> checkSpace(Actor actor, UUID spaceId, HttpServletRequest request) {
        if (actor == null) {
            return Optional.of(problems.response(request, 401, null));
        }
        if (!STAFF.contains(actor.role())) {
            return Optional.of(problems.response(request, 403, null));
        }
        return switch (policy.check(spaceId, STAFF)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    private Optional<UUID> currentSpace(UUID nodeId) {
        return jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId).query(UUID.class)
                .optional();
    }

    private static Actor actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? a : null;
    }
}
