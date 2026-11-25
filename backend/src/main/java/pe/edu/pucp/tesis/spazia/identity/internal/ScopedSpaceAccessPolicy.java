package pe.edu.pucp.tesis.spazia.identity.internal;

import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;

/**
 * Autorización por espacio con el rol y la asignación leídos de la base en cada petición (INV-05, SPEC-003 R10, DLT-037): un espacio
 * inexistente o que no está activo no es visible para quien no es {@code admin} (404); uno activo fuera de su alcance o de los roles
 * de la operación responde 403. {@code admin} tiene alcance global; {@code operator}, el de su {@code space_assignment}; {@code user}
 * lee los espacios activos [SUPUESTO: la asignación acota a los operadores, 02 §3.2].
 */
@Component
class ScopedSpaceAccessPolicy implements SpaceAccessPolicy {

    private final JdbcClient jdbc;

    ScopedSpaceAccessPolicy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Decision check(UUID spaceId, Set<String> allowedRoles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return Decision.FORBIDDEN;
        }
        // El rol sale de las autoridades del contexto; el usuario, solo si la sesión lo resolvió (sin él no hay asignación: falla cerrada).
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(java.util.stream.Collectors.toSet());
        String role = roles.contains("ROLE_admin") ? "admin" : roles.contains("ROLE_operator") ? "operator"
                : roles.contains("ROLE_user") ? "user" : null;
        if (role == null) {
            return Decision.FORBIDDEN;
        }
        UUID userId = auth.getPrincipal() instanceof Actor actor ? actor.userId() : new UUID(0, 0);
        boolean admin = "admin".equals(role);
        record Row(String status, boolean assigned) {
        }
        Row row = jdbc.sql("""
                        SELECT s.status, EXISTS (SELECT 1 FROM space_assignment a
                                                  WHERE a.app_user_id = :user AND a.space_id = s.space_id)
                        FROM space s WHERE s.space_id = :space
                        """)
                .param("user", userId).param("space", spaceId)
                .query((rs, i) -> new Row(rs.getString(1), rs.getBoolean(2))).optional().orElse(null);
        if (row == null || (!admin && !"active".equals(row.status()))) {
            return Decision.NOT_VISIBLE;
        }
        boolean inScope = admin || !"operator".equals(role) || row.assigned();
        return inScope && allowedRoles.contains(role) ? Decision.ALLOWED : Decision.FORBIDDEN;
    }
}
