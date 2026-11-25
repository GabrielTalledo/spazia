package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Autorización de las rutas de nodos (INV-05, DLT-036, DLT-037): rol de la persona de la petición, rutas globales solo para los roles
 * de la operación y alcance por espacio del {@code operator}, que se decide una sola vez en el servidor con {@link SpaceAccessPolicy}.
 */
@Component
class NodeAccess {

    static final Set<String> STAFF = Set.of("operator", "admin");
    static final Set<String> ADMIN = Set.of("admin");

    /** Persona de la petición; {@code role} es {@code none} si no hay sesión reconocida. */
    record Caller(UUID userId, String role) {

        boolean admin() {
            return "admin".equals(role);
        }
    }

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    NodeAccess(SpaceAccessPolicy policy, ProblemFactory problems) {
        this.policy = policy;
        this.problems = problems;
    }

    Caller caller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return new Caller(null, "none");
        }
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(java.util.stream.Collectors.toSet());
        String role = roles.contains("ROLE_admin") ? "admin" : roles.contains("ROLE_operator") ? "operator"
                : roles.contains("ROLE_user") ? "user" : "none";
        return new Caller(auth.getPrincipal() instanceof Actor actor ? actor.userId() : null, role);
    }

    /** 403 si el rol de la persona no está entre los de la operación; vacío si puede continuar. */
    Optional<ResponseEntity<?>> requireRole(Caller caller, Set<String> allowed, HttpServletRequest request) {
        return allowed.contains(caller.role()) ? Optional.empty() : Optional.of(problems.response(request, 403, null));
    }

    /** Si la persona puede ver el nodo en una ruta global: {@code admin} siempre; {@code operator}, solo los de sus espacios. */
    boolean visible(Caller caller, NodeStore.Row node) {
        if (caller.admin()) {
            return true;
        }
        return "operator".equals(caller.role()) && node.spaceId() != null
                && policy.check(node.spaceId(), STAFF) == SpaceAccessPolicy.Decision.ALLOWED;
    }

    /** Decisión de la política para un espacio en una ruta espejo: 404 si no es visible, 403 si está fuera de alcance. */
    Optional<ResponseEntity<?>> checkSpace(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        return switch (policy.check(spaceId, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }
}
