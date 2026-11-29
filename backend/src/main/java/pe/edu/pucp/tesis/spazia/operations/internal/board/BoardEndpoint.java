package pe.edu.pucp.tesis.spazia.operations.internal.board;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Base de las rutas del tablero y las incidencias: ámbito por espacio decidido en el servidor (INV-05, DLT-037: 403 si el espacio es
 * visible y está fuera de alcance, 404 si no es visible) y errores RFC 9457.
 */
public abstract class BoardEndpoint {

    public static final Set<String> STAFF = Set.of("operator", "admin");

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    protected BoardEndpoint(SpaceAccessPolicy policy, ProblemFactory problems) {
        this.policy = policy;
        this.problems = problems;
    }

    /** Exige que el actor tenga el espacio con uno de los roles. */
    protected void require(UUID spaceId, Set<String> roles) {
        switch (policy.check(spaceId, roles)) {
            case ALLOWED -> { }
            case NOT_VISIBLE -> throw BoardException.notFound();
            case FORBIDDEN -> throw new Forbidden();
        }
    }

    protected SpaceAccessPolicy.Decision decide(UUID spaceId, Set<String> roles) {
        return policy.check(spaceId, roles);
    }

    protected static Actor actor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Actor actor) {
            return actor;
        }
        throw new Forbidden();
    }

    protected static RuntimeException forbidden() {
        return new Forbidden();
    }

    @ExceptionHandler(BoardException.class)
    ResponseEntity<?> rejected(BoardException e, HttpServletRequest request) {
        List<FieldIssue> errors = e.field() == null ? null : List.of(new FieldIssue(e.field(), e.getMessage()));
        ResponseEntity<Problem> response = problems.response(request, e.status(), e.code(), errors);
        if (e.retryAfterSeconds() > 0) {
            return ResponseEntity.status(e.status()).headers(response.getHeaders())
                    .header("Retry-After", Long.toString(e.retryAfterSeconds())).body(response.getBody());
        }
        return e.location() == null ? response
                : ResponseEntity.status(e.status()).headers(response.getHeaders()).location(e.location())
                        .body(new ExistingWorkItem(response.getBody(), e.existingWorkItemId()));
    }

    @ExceptionHandler(Forbidden.class)
    ResponseEntity<Problem> outOfScope(HttpServletRequest request) {
        return problems.response(request, 403, null);
    }

    /** Problem RFC 9457 con la extensión que identifica la tarea existente (SPEC-029 R5). */
    private record ExistingWorkItem(@JsonUnwrapped Problem problem, @JsonProperty("work_item_id") UUID workItemId) {
    }

    /** Fuera del alcance del actor. */
    static final class Forbidden extends RuntimeException {
    }
}
