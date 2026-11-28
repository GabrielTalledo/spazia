package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Acceso y auditoría comunes de las campañas de validación (FE-69, DLT-017, DLT-037): 401 sin sesión, 403 por rol o espacio visible
 * fuera de alcance, 404 si el espacio es invisible o ajeno. Audita con el evento de shared que audit escribe (DLT-019).
 */
@Component
class ValidationAccess {

    static final Set<String> STAFF = Set.of("operator", "admin");
    static final Set<String> ADMIN = Set.of("admin");

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;

    ValidationAccess(SpaceAccessPolicy policy, ProblemFactory problems, ApplicationEventPublisher events) {
        this.policy = policy;
        this.problems = problems;
        this.events = events;
    }

    Optional<ResponseEntity<?>> deny(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        Actor actor = actor();
        if (actor == null) {
            return Optional.of(problems.response(request, 401, null));
        }
        return switch (policy.check(spaceId, roles)) {
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
            case ALLOWED -> roles.contains(actor.role()) ? Optional.empty() : Optional.of(problems.response(request, 403, null));
        };
    }

    static Actor actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? a : null;
    }

    void audit(String action, String entityType, UUID entityId, UUID spaceId, UUID actorId, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, entityType, entityId, spaceId, actorId, detail));
    }
}
