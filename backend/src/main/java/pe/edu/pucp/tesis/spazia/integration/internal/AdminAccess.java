package pe.edu.pucp.tesis.spazia.integration.internal;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;

/**
 * Comprobaciones comunes de la administración de integraciones (SPEC-022 §2.2, R18; D-44): solo el administrador opera clientes y
 * webhooks, y los cambios sensibles exigen segundo factor reciente en la sesión.
 */
@Component
class AdminAccess {

    private final SessionAssurance assurance;

    AdminAccess(SessionAssurance assurance) {
        this.assurance = assurance;
    }

    boolean isAdmin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_admin".equals(a.getAuthority()));
    }

    boolean totpRecent(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies != null && Arrays.stream(cookies).filter(c -> SessionResolver.COOKIE.equals(c.getName())).findFirst()
                .map(c -> assurance.totpRecent(c.getValue())).orElse(false);
    }

    static UUID actorId(Authentication auth) {
        return auth != null && auth.getPrincipal() instanceof Actor a ? a.userId() : null;
    }
}
