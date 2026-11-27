package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Autorización de las rutas de reportes (INV-05, DLT-036, DLT-037): rol de la petición, 404 si el espacio no es visible y 403 si
 * es visible pero queda fuera del alcance o del rol; la decisión la toma {@link SpaceAccessPolicy} una sola vez en el servidor.
 */
@Component
public class ReportingAccess {

    public static final Set<String> ALL = Set.of("user", "operator", "admin");
    public static final Set<String> STAFF = Set.of("operator", "admin");
    public static final Set<String> ADMIN = Set.of("admin");

    /** Persona de la petición; {@code role} es {@code none} sin sesión reconocida. */
    public record Caller(UUID userId, String role) {

        public boolean admin() {
            return "admin".equals(role);
        }

        public boolean user() {
            return "user".equals(role);
        }
    }

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;

    ReportingAccess(SpaceAccessPolicy policy, ProblemFactory problems, JdbcClient jdbc) {
        this.policy = policy;
        this.problems = problems;
        this.jdbc = jdbc;
    }

    public Caller caller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return new Caller(null, "none");
        }
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toSet());
        String role = roles.contains("ROLE_admin") ? "admin" : roles.contains("ROLE_operator") ? "operator"
                : roles.contains("ROLE_user") ? "user" : "none";
        return new Caller(auth.getPrincipal() instanceof Actor actor ? actor.userId() : null, role);
    }

    /** 404 si el espacio no es visible, 403 si está fuera de alcance o el rol no está entre {@code roles}; vacío si puede seguir. */
    public Optional<ResponseEntity<?>> checkSpace(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        return switch (policy.check(spaceId, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    public Optional<ResponseEntity<?>> requireRole(Caller caller, Set<String> roles, HttpServletRequest request) {
        return roles.contains(caller.role()) ? Optional.empty() : Optional.of(problems.response(request, 403, null));
    }

    /** Espacios no archivados que la persona del personal puede consultar (comparación entre espacios, FE-46). */
    public List<UUID> staffScope() {
        return jdbc.sql("SELECT space_id FROM space WHERE status <> 'archived' ORDER BY name").query(UUID.class).list().stream()
                .filter(id -> policy.check(id, STAFF) == SpaceAccessPolicy.Decision.ALLOWED).toList();
    }

    public ResponseEntity<?> status(HttpServletRequest request, int status) {
        return problems.response(request, status, null);
    }

    public ResponseEntity<?> invalid(HttpServletRequest request, List<FieldIssue> issues) {
        return problems.response(request, 400, issues);
    }

    /** 422 con un detalle legible en español (por ejemplo, el máximo de filas de una exportación). */
    public ResponseEntity<?> unprocessable(HttpServletRequest request, String detail, List<FieldIssue> issues) {
        Problem base = problems.build(request, 422, issues);
        Problem withDetail = new Problem(base.type(), base.title(), 422, detail, base.code(), base.correlationId(), base.errors());
        return ResponseEntity.status(422).contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(withDetail);
    }
}
