package pe.edu.pucp.tesis.spazia.shared.internal;

import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;

/**
 * Política por defecto mientras {@code identity} no la reemplaza (INV-05): exige uno de los roles de la operación y solo deja pasar
 * a {@code admin}, cuyo alcance es global. Sin {@code space_assignment} que consultar, cierra el paso a los demás roles (falla cerrada).
 * Se retira cuando identity publique su implementación.
 */
@Component
class RoleOnlySpaceAccessPolicy implements SpaceAccessPolicy {

    @Override
    public Decision check(UUID spaceId, Set<String> allowedRoles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return Decision.FORBIDDEN;
        }
        Set<String> roles = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5)).collect(java.util.stream.Collectors.toSet());
        boolean allowed = roles.stream().anyMatch(allowedRoles::contains);
        return allowed && roles.contains("admin") ? Decision.ALLOWED : Decision.FORBIDDEN;
    }
}
