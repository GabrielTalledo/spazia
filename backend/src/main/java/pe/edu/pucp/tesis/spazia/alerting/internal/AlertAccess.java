package pe.edu.pucp.tesis.spazia.alerting.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Autorización y errores de las rutas de alertas (INV-05, DLT-037): las alertas y sus reglas son de operador y administrador, por
 * espacio y en el servidor; los rechazos salen como Problem RFC 9457 en español con su {@code code} estable.
 */
@Component
class AlertAccess {

    static final Set<String> STAFF = Set.of("operator", "admin");

    /** Rechazo de una regla del ciclo de vida con su estado HTTP y su motivo estable. */
    static class AlertException extends RuntimeException {
        private final int status;
        private final String code;
        private final transient List<FieldIssue> errors;

        AlertException(int status, String code, String message) {
            this(status, code, message, List.of());
        }

        AlertException(int status, String code, String message, List<FieldIssue> errors) {
            super(message, null, false, false);
            this.status = status;
            this.code = code;
            this.errors = errors;
        }

        String code() {
            return code;
        }
    }

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    AlertAccess(SpaceAccessPolicy policy, ProblemFactory problems) {
        this.policy = policy;
        this.problems = problems;
    }

    /** Persona de la petición, para el registro de auditoría. */
    UUID actorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor actor ? actor.userId() : null;
    }

    /** 404 si el espacio no es visible, 403 si está fuera de alcance; vacío si puede continuar. */
    Optional<ResponseEntity<?>> check(UUID spaceId, HttpServletRequest request) {
        return switch (policy.check(spaceId, STAFF)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    ResponseEntity<?> notFound(HttpServletRequest request) {
        return problems.response(request, 404, null);
    }

    ResponseEntity<?> badRequest(HttpServletRequest request, List<FieldIssue> issues) {
        return problem(request, new AlertException(400, null, null, issues));
    }

    ResponseEntity<?> problem(HttpServletRequest request, AlertException e) {
        Problem base = problems.build(request, e.status, e.errors);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", base.type());
        body.put("title", base.title());
        body.put("status", base.status());
        if (e.getMessage() != null) {
            body.put("detail", e.getMessage());
        }
        body.put("correlation_id", base.correlationId());
        if (e.code != null) {
            body.put("code", e.code);
        }
        if (!e.errors.isEmpty()) {
            body.put("errors", e.errors);
        }
        return ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
