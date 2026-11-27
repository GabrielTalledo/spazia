package pe.edu.pucp.tesis.spazia.audit.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/**
 * Persona de la petición y alcance de espacios para consultar registros (INV-05, 02 §3.2): {@code admin} ve todo y el {@code operator},
 * solo los espacios de su asignación. La asignación se lee de la base en cada petición, nunca de la sesión (falla cerrada).
 */
@Component
class LogQueryAccess {

    /** Persona de la petición; {@code role} es {@code none} sin sesión reconocida. */
    record Caller(UUID userId, String role) {

        boolean admin() {
            return "admin".equals(role);
        }
    }

    private final JdbcClient jdbc;

    LogQueryAccess(JdbcClient jdbc) {
        this.jdbc = jdbc;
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

    /** Espacios asignados al operador (la asignación pertenece a identity; aquí solo se lee su alcance). */
    List<UUID> assignedSpaces(UUID userId) {
        return jdbc.sql("SELECT space_id FROM space_assignment WHERE app_user_id = ?").param(userId).query(UUID.class).list();
    }
}
