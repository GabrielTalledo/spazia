package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;

/**
 * Control de «TOTP reciente» para cortar o reactivar un nodo (DLT-028, decisión 9 del lote): en F1 es el {@code mfa_verified} de la
 * sesión vigente; la ventana de 10 minutos llega con la verificación de {@code identity} en F2 [NO VERIFICADO hasta F2]. Falla cerrado:
 * sin sesión, sin cookie o con la sesión sin verificar, devuelve falso.
 */
@Component
class TotpCheck {

    private final JdbcClient jdbc;

    TotpCheck(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean recent(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie c : cookies) {
            if (SessionResolver.COOKIE.equals(c.getName())) {
                return jdbc.sql("SELECT mfa_verified FROM user_session WHERE token_hash = ? AND revoked_at IS NULL")
                        .param(hash(c.getValue())).query(Boolean.class).optional().orElse(false);
            }
        }
        return false;
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
