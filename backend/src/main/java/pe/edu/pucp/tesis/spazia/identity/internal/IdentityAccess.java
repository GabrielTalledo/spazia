package pe.edu.pucp.tesis.spazia.identity.internal;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Autorización de las rutas del módulo (INV-05, R11, R13): rol del actor leído de la sesión que resolvió el servidor, exigencia de
 * {@code admin} y de TOTP reciente en las acciones sensibles, y manejo de la cookie {@code __Host-session}.
 */
@Component
class IdentityAccess {

    static final String CSRF_COOKIE = "XSRF-TOKEN";

    private final ProblemFactory problems;
    private final SessionAssurance assurance;

    IdentityAccess(ProblemFactory problems, SessionAssurance assurance) {
        this.problems = problems;
        this.assurance = assurance;
    }

    /** Actor de la petición, o vacío si no hay sesión reconocida. */
    Optional<Actor> actor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? Optional.of(a) : Optional.empty();
    }

    /** Cualquier sesión válida, incluida la del administrador que aún no validó el segundo factor. */
    Optional<ResponseEntity<?>> requireSession(HttpServletRequest request) {
        return actor().isPresent() ? Optional.empty() : Optional.of(problems.response(request, 401, null));
    }

    /** Sesión con rol completo: el administrador sin segundo factor validado no pasa. */
    Optional<ResponseEntity<?>> requireRole(HttpServletRequest request, String... roles) {
        Optional<Actor> actor = actor();
        if (actor.isEmpty()) {
            return Optional.of(problems.response(request, 401, null));
        }
        return java.util.Arrays.asList(roles).contains(actor.get().role()) ? Optional.empty()
                : Optional.of(problems.response(request, 403, null));
    }

    /** Acción sensible (D-09, R11): {@code admin} con TOTP validado en los últimos 10 min; si no, 403 {@code totp_required}. */
    Optional<ResponseEntity<?>> requireSensitiveAdmin(HttpServletRequest request) {
        if (actor().filter(a -> SessionDirectory.TOTP_PENDING.equals(a.role())).isPresent()) {
            return Optional.of(problems.response(request, 403, "totp_required", null));
        }
        Optional<ResponseEntity<?>> denied = requireRole(request, "admin");
        if (denied.isPresent()) {
            return denied;
        }
        return sessionToken(request).filter(assurance::totpRecent).isPresent() ? Optional.empty()
                : Optional.of(problems.response(request, 403, "totp_required", null));
    }

    Optional<String> sessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie c : cookies) {
                if (SessionResolver.COOKIE.equals(c.getName()) && !c.getValue().isBlank()) {
                    return Optional.of(c.getValue());
                }
            }
        }
        return Optional.empty();
    }

    /** Cookie de sesión opaca: HttpOnly, Secure, SameSite=Lax, Path=/ y sin Domain (requisitos del prefijo {@code __Host-}). */
    static ResponseCookie sessionCookie(String token, long maxAgeSeconds) {
        return ResponseCookie.from(SessionResolver.COOKIE, token).httpOnly(true).secure(true).sameSite("Lax").path("/")
                .maxAge(maxAgeSeconds).build();
    }

    /** Valor que la interfaz lee para el encabezado anti-CSRF; no da acceso por sí solo. */
    static ResponseCookie csrfCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from(CSRF_COOKIE, value).httpOnly(false).secure(true).sameSite("Lax").path("/").maxAge(maxAgeSeconds).build();
    }

    /** Valor anti-CSRF ligado a la sesión: derivado de su identificador, de modo que cambia al rotar. */
    static String csrfValue(String sessionToken) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(SessionDirectory.sha256("csrf:" + sessionToken));
    }

    static String ipTrunc(HttpServletRequest request) {
        String ip = request.getRemoteAddr() == null ? "0.0.0.0" : request.getRemoteAddr();
        if (ip.contains(":")) {
            String[] g = ip.split(":");
            return String.join(":", java.util.Arrays.copyOf(g, Math.min(4, g.length))) + "::";
        }
        int last = ip.lastIndexOf('.');
        return last > 0 ? ip.substring(0, last) + ".0" : ip;
    }
}
