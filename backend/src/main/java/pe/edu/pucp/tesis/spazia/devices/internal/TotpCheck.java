package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;

/**
 * Control de «TOTP reciente» para cortar o reactivar un nodo (DLT-028, decisión 9 del lote): lo decide {@code identity} por la API
 * {@link SessionAssurance}. Falla cerrado: sin cookie o sin sesión verificada, devuelve falso.
 */
@Component
class TotpCheck {

    private final SessionAssurance assurance;

    TotpCheck(SessionAssurance assurance) {
        this.assurance = assurance;
    }

    boolean recent(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie c : cookies) {
            if (SessionResolver.COOKIE.equals(c.getName())) {
                return assurance.totpRecent(c.getValue());
            }
        }
        return false;
    }
}
