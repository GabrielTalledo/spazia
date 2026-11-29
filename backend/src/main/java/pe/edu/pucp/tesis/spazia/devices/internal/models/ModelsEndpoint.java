package pe.edu.pucp.tesis.spazia.devices.internal.models;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import pe.edu.pucp.tesis.spazia.devices.internal.WriteRateLimit;
import pe.edu.pucp.tesis.spazia.devices.internal.WriteRateLimited;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** Base de las rutas de modelos y agentes: autorización del lado del servidor, TOTP y errores RFC 9457 (SPEC-023 R5, R14, §2.4). */
abstract class ModelsEndpoint {

    static final Set<String> ADMIN = Set.of("admin");
    static final Set<String> STAFF = Set.of("admin", "operator");
    private static final String TOTP = "totp_required";

    private ProblemFactory problems;
    private SpaceAccessPolicy spaces;
    private SessionAssurance assurance;
    private WriteRateLimit writes;

    @Autowired
    final void setWriteRateLimit(WriteRateLimit writes) {
        this.writes = writes;
    }

    /** 30 escrituras por minuto y persona (DLT-028); al agotarse, 429 con {@code Retry-After}. */
    void limitWrites(Actor actor) {
        writes.take(actor.userId());
    }

    /** Colaboradores comunes, inyectados por método para no repetirlos en el constructor de cada controlador. */
    @Autowired
    final void setCollaborators(ProblemFactory problems, SpaceAccessPolicy spaces, SessionAssurance assurance) {
        this.problems = problems;
        this.spaces = spaces;
        this.assurance = assurance;
    }

    /** Persona autenticada con uno de los roles; 401 sin sesión y 403 con otro rol. */
    Actor require(Set<String> roles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Actor actor)) {
            throw new ModelError(401, null, null);
        }
        if (!roles.contains(actor.role())) {
            throw new ModelError(403, null, null);
        }
        return actor;
    }

    Actor requireSpace(UUID spaceId) {
        Actor actor = require(STAFF);
        SpaceAccessPolicy.Decision decision = spaces.check(spaceId, STAFF);
        if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
            throw new ModelError(decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null, null);
        }
        return actor;
    }

    boolean seesSpace(UUID spaceId) {
        return spaces.check(spaceId, STAFF) == SpaceAccessPolicy.Decision.ALLOWED;
    }

    void requireTotp(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (SessionResolver.COOKIE.equals(cookie.getName()) && assurance.totpRecent(cookie.getValue())) {
                    return;
                }
            }
        }
        throw new ModelError(403, TOTP, null);
    }

    @ExceptionHandler(WriteRateLimited.class)
    ResponseEntity<?> limited(WriteRateLimited limited, HttpServletRequest request) {
        return ResponseEntity.status(429).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header("Retry-After", Integer.toString(limited.retryAfterSeconds())).body(problems.build(request, 429, null));
    }

    @ExceptionHandler(ModelError.class)
    ResponseEntity<?> problem(ModelError error, HttpServletRequest request) {
        if (TOTP.equals(error.field)) {
            return problems.response(request, 403, TOTP, null);
        }
        List<FieldIssue> issues = error.field == null ? null : List.of(new FieldIssue(error.field, error.getMessage()));
        return error.code == null ? problems.response(request, error.status, issues)
                : problems.response(request, error.status, error.code, issues);
    }
}
