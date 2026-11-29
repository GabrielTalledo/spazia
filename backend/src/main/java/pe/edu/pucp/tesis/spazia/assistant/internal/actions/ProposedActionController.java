package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Bandeja de propuestas del asistente (listProposedActions, getProposedAction, confirmProposedAction, rejectProposedAction; SPEC-028
 * §2.1, R15, R16, R20): ámbito {@code own}; la confirmación solo llega por esta ruta, nunca desde el modelo (INV-09).
 */
@RestController
class ProposedActionController {

    private static final Set<String> STATUSES = Set.of("pending", "confirmed", "rejected", "expired", "failed");

    private final ProposalDecisions decisions;
    private final ProblemFactory problems;

    ProposedActionController(ProposalDecisions decisions, ProblemFactory problems) {
        this.decisions = decisions;
        this.problems = problems;
    }

    @GetMapping("/api/v1/assistant/proposed-actions")
    ResponseEntity<?> list(@RequestParam(name = "status", required = false) String status,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false, defaultValue = "20") int limit, Authentication auth,
                           HttpServletRequest request) {
        Instant at = null;
        UUID id = null;
        try {
            if (cursor != null) {
                String[] parts = cursor.split("~", 2);
                at = Instant.parse(parts[0]);
                id = UUID.fromString(parts[1]);
            }
        } catch (RuntimeException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        if ((status != null && !STATUSES.contains(status)) || limit < 1 || limit > 50) {
            return problems.response(request, 400, List.of(new FieldIssue(status != null && !STATUSES.contains(status) ? "status"
                    : "limit", "Valor no admitido.")));
        }
        return ResponseEntity.ok(decisions.page(actor(auth).userId(), status, at, id, limit));
    }

    @GetMapping("/api/v1/assistant/proposed-actions/{action_id}")
    ResponseEntity<?> get(@PathVariable("action_id") UUID actionId, Authentication auth, HttpServletRequest request) {
        return respond(decisions.get(actionId, actor(auth).userId()), request);
    }

    @PostMapping("/api/v1/assistant/proposed-actions/{action_id}/confirm")
    ResponseEntity<?> confirm(@PathVariable("action_id") UUID actionId, Authentication auth, HttpServletRequest request) {
        Actor actor = actor(auth);
        return respond(decisions.confirm(actionId, actor.userId(), actor.role()), request);
    }

    @PostMapping("/api/v1/assistant/proposed-actions/{action_id}/reject")
    ResponseEntity<?> reject(@PathVariable("action_id") UUID actionId, Authentication auth, HttpServletRequest request) {
        return respond(decisions.reject(actionId, actor(auth).userId()), request);
    }

    private ResponseEntity<?> respond(ProposalDecisions.Decision d, HttpServletRequest request) {
        if (d.status() == 200) {
            return ResponseEntity.ok(d.body());
        }
        return d.code() == null ? problems.response(request, d.status(), null) : problems.response(request, d.status(), d.code(), null);
    }

    private static Actor actor(Authentication auth) {
        return (Actor) auth.getPrincipal();
    }
}
