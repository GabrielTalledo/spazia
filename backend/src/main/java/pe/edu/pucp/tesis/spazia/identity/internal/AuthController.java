package pe.edu.pucp.tesis.spazia.identity.internal;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Ingreso OIDC con PKCE, cierre de sesión y segundo factor (SPEC-003 R6 a R11, D-09, RF-09). {@code /auth/login} y
 * {@code /auth/callback} son las únicas rutas anónimas de datos (INV-05). Un dominio enviado como parámetro se ignora: la decisión
 * sale solo de las listas del servidor. Los tokens del proveedor se descartan tras validarlos.
 */
@RestController
class AuthController {

    private static final String OIDC_COOKIE = "__Host-oidc";
    private static final Pattern RETURN_TO = Pattern.compile("^/[A-Za-z0-9/_-]*$");
    private static final Pattern CODE = Pattern.compile("^[0-9]{6}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final IdentityProvider provider;
    private final LoginService login;
    private final SessionService sessions;
    private final TotpService totp;
    private final SecretKeys keys;
    private final IdentityAccess access;
    private final ProfileService profiles;
    private final ProblemFactory problems;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    AuthController(IdentityProvider provider, LoginService login, SessionService sessions, TotpService totp, SecretKeys keys,
                   IdentityAccess access, ProfileService profiles, ProblemFactory problems,
                   org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.provider = provider;
        this.login = login;
        this.sessions = sessions;
        this.totp = totp;
        this.keys = keys;
        this.access = access;
        this.profiles = profiles;
        this.problems = problems;
        this.jdbc = jdbc;
    }

    @GetMapping("/auth/login")
    ResponseEntity<?> startLogin(@RequestParam(name = "return_to", required = false) String returnTo, HttpServletRequest request) {
        if (returnTo != null && !RETURN_TO.matcher(returnTo).matches()) {
            return problems.response(request, 400, List.of(new FieldIssue("return_to", "La ruta de retorno no es válida.")));
        }
        String state = random();
        String nonce = random();
        String verifier = random() + random();
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(verifier));
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                (state + "|" + nonce + "|" + verifier + "|" + (returnTo == null ? "/" : returnTo)).getBytes(StandardCharsets.UTF_8));
        URI target = provider.authorizationUri(state, nonce, challenge);
        return ResponseEntity.status(HttpStatus.FOUND).location(target)
                .header(HttpHeaders.SET_COOKIE, org.springframework.http.ResponseCookie.from(OIDC_COOKIE, payload + "." + keys.mac(payload))
                        .httpOnly(true).secure(true).sameSite("Lax").path("/").maxAge(600).build().toString())
                .build();
    }

    @GetMapping("/auth/callback")
    ResponseEntity<?> completeLogin(@RequestParam(name = "code", required = false) String code,
                                    @RequestParam(name = "state", required = false) String state, HttpServletRequest request) {
        String[] saved = savedFlow(request);
        ResponseEntity.BodyBuilder clear = ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.SET_COOKIE, expiredOidcCookie());
        if (code == null || code.isBlank()) {
            return clear.location(URI.create("/login?error=failed")).build();
        }
        if (saved == null || state == null || !MessageDigest.isEqual(saved[0].getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8))) {
            return problems.response(request, 403, null);
        }
        LoginService.Outcome outcome;
        try {
            IdentityProvider.Claims claims = provider.exchange(code, saved[2], saved[1]);
            outcome = login.complete(claims, IdentityAccess.ipTrunc(request), userAgent(request));
        } catch (IdentityProvider.LoginException e) {
            return problems.response(request, 403, null);
        }
        return switch (outcome.kind()) {
            case PENDING -> clear.location(URI.create("/login?status=pending")).build();
            case REJECTED -> clear.location(URI.create("/login?error=not_allowed")).build();
            case SESSION -> clear.header(HttpHeaders.SET_COOKIE, IdentityAccess.sessionCookie(outcome.token(), cookieAge(outcome)).toString())
                    .header(HttpHeaders.SET_COOKIE, IdentityAccess.csrfCookie(IdentityAccess.csrfValue(outcome.token()), cookieAge(outcome)).toString())
                    .location(URI.create(outcome.totpRequired() ? "/login?step=totp" : saved[3])).build();
        };
    }

    @DeleteMapping("/api/v1/auth/sessions/current")
    ResponseEntity<?> logout(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireSession(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        access.sessionToken(request).ifPresent(sessions::delete);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, IdentityAccess.sessionCookie("", 0).toString())
                .header(HttpHeaders.SET_COOKIE, IdentityAccess.csrfCookie("", 0).toString()).build();
    }

    @PostMapping("/api/v1/auth/totp-enrollment")
    ResponseEntity<?> startTotpEnrollment(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "admin", SessionDirectory.TOTP_PENDING);
        if (denied.isPresent()) {
            return denied.get();
        }
        Actor actor = access.actor().orElseThrow();
        String email = jdbc.sql("SELECT email FROM app_user WHERE app_user_id = ?").param(actor.userId()).query(String.class).single();
        return totp.startEnrollment(actor.userId(), email)
                .<ResponseEntity<?>>map(uri -> ResponseEntity.status(HttpStatus.CREATED).body(Map.of("otpauth_uri", uri)))
                .orElseGet(() -> problems.response(request, 409, "totp_already_enrolled", null));
    }

    @PostMapping("/api/v1/auth/sessions/totp")
    ResponseEntity<?> verifyTotp(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "admin", SessionDirectory.TOTP_PENDING);
        if (denied.isPresent()) {
            return denied.get();
        }
        String code = body.isObject() && body.size() == 1 ? body.path("code").asString("") : "";
        if (!CODE.matcher(code).matches()) {
            return problems.response(request, 400, List.of(new FieldIssue("code", "El código debe tener 6 dígitos.")));
        }
        Actor actor = access.actor().orElseThrow();
        TotpService.Verification v = totp.verify(actor.userId(), code);
        switch (v.result()) {
            case LOCKED:
                return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, String.valueOf(TotpService.LOCK.toSeconds()))
                        .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                        .body(problems.build(request, 429, "totp_locked", null));
            case INVALID:
                return problems.response(request, 403, "totp_invalid", null);
            case NO_FACTOR:
                return problems.response(request, 403, "totp_not_enrolled", null);
            default:
                break;
        }
        Optional<String> rotated = access.sessionToken(request).flatMap(sessions::elevate);
        if (rotated.isEmpty()) {
            return problems.response(request, 401, null);
        }
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("state", "authenticated");
        profiles.me(actor.userId()).ifPresent(m -> state.put("user", m));
        if (v.recoveryCodes() != null) {
            state.put("recovery_codes", v.recoveryCodes());
        }
        long age = SessionService.ABSOLUTE_STAFF.toSeconds();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, IdentityAccess.sessionCookie(rotated.get(), age).toString())
                .header(HttpHeaders.SET_COOKIE, IdentityAccess.csrfCookie(IdentityAccess.csrfValue(rotated.get()), age).toString())
                .body(state);
    }

    /** Estado del flujo guardado en la cookie temporal firmada: {@code [state, nonce, verifier, returnTo]}, o nulo si no es válida. */
    private String[] savedFlow(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (OIDC_COOKIE.equals(c.getName())) {
                int dot = c.getValue().lastIndexOf('.');
                if (dot < 0 || !MessageDigest.isEqual(keys.mac(c.getValue().substring(0, dot)).getBytes(StandardCharsets.UTF_8),
                        c.getValue().substring(dot + 1).getBytes(StandardCharsets.UTF_8))) {
                    return null;
                }
                try {
                    String[] parts = new String(Base64.getUrlDecoder().decode(c.getValue().substring(0, dot)), StandardCharsets.UTF_8)
                            .split("\\|", 4);
                    return parts.length == 4 && RETURN_TO.matcher(parts[3]).matches() ? parts : null;
                } catch (IllegalArgumentException e) {
                    return null;
                }
            }
        }
        return null;
    }

    private static String expiredOidcCookie() {
        return org.springframework.http.ResponseCookie.from(OIDC_COOKIE, "").httpOnly(true).secure(true).sameSite("Lax").path("/")
                .maxAge(0).build().toString();
    }

    private static long cookieAge(LoginService.Outcome outcome) {
        return outcome.totpRequired() ? SessionService.ABSOLUTE_STAFF.toSeconds() : SessionService.ABSOLUTE_USER.toSeconds();
    }

    private static String userAgent(HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        return ua == null ? "" : ua;
    }

    private static String random() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
