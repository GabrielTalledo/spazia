package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Autorización por espacio en el servidor para los controladores de {@code space} (INV-05, DLT-037): traduce la decisión de
 * {@link SpaceAccessPolicy} a 403 o 404 con problema RFC 9457 y expone el rol y la persona de la petición.
 */
@Component
class SpaceCaller {

    private final SpaceAccessPolicy access;
    private final ProblemFactory problems;

    SpaceCaller(SpaceAccessPolicy access, ProblemFactory problems) {
        this.access = access;
        this.problems = problems;
    }

    /** Vacío si el actor puede actuar sobre el espacio con alguno de los roles; si no, la respuesta de error. */
    Optional<ResponseEntity<?>> authorize(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        return switch (access.check(spaceId, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    /** Rol de la petición: {@code admin}, {@code operator}, {@code user} o nulo. */
    String role() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return null;
        }
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toSet());
        return roles.contains("ROLE_admin") ? "admin" : roles.contains("ROLE_operator") ? "operator"
                : roles.contains("ROLE_user") ? "user" : null;
    }

    /** Persona de la petición; sin sesión resuelta, el identificador nulo (falla cerrada, como la política de acceso). */
    UUID userId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor actor ? actor.userId() : new UUID(0, 0);
    }
}
