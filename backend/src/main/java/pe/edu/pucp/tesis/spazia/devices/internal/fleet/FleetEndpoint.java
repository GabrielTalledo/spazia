package pe.edu.pucp.tesis.spazia.devices.internal.fleet;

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

/**
 * Base de las rutas de flota de SPEC-027 (§2.4, DLT-028, DLT-037): rol en el servidor, TOTP reciente en baja, rotación y promoción,
 * alcance por espacio del {@code operator} y errores RFC 9457 con el código estable del contrato.
 */
public abstract class FleetEndpoint {

    protected static final Set<String> ADMIN = Set.of("admin");
    protected static final Set<String> STAFF = Set.of("admin", "operator");
    private static final String TOTP = "totp_required";

    private ProblemFactory problems;
    private SpaceAccessPolicy spaces;
    private SessionAssurance assurance;
    private WriteRateLimit writes;

    @Autowired
    public final void setWriteRateLimit(WriteRateLimit writes) {
        this.writes = writes;
    }

    /** 30 escrituras por minuto y persona (DLT-028); al agotarse, 429 con {@code Retry-After}. */
    protected void limitWrites(Actor actor) {
        writes.take(actor.userId());
    }

    @Autowired
    public final void setFleetCollaborators(ProblemFactory problems, SpaceAccessPolicy spaces, SessionAssurance assurance) {
        this.problems = problems;
        this.spaces = spaces;
        this.assurance = assurance;
    }

    /** Persona con uno de los roles; 401 sin sesión y 403 con otro rol. */
    protected Actor require(Set<String> roles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Actor actor)) {
            throw new FleetError(401, null, null, null);
        }
        if (!roles.contains(actor.role())) {
            throw FleetError.forbidden();
        }
        return actor;
    }

    /** 404 si el espacio no es visible para la persona y 403 si está fuera de su alcance (DLT-037). */
    protected void requireSpace(UUID spaceId) {
        SpaceAccessPolicy.Decision decision = spaces.check(spaceId, STAFF);
        if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
            throw decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? FleetError.notFound() : FleetError.forbidden();
        }
    }

    /** Si la persona actúa sobre el espacio: {@code admin} siempre; {@code operator}, solo en los suyos. */
    protected boolean sees(Actor actor, UUID spaceId) {
        return "admin".equals(actor.role())
                || spaceId != null && spaces.check(spaceId, STAFF) == SpaceAccessPolicy.Decision.ALLOWED;
    }

    protected void requireTotp(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (SessionResolver.COOKIE.equals(cookie.getName()) && assurance.totpRecent(cookie.getValue())) {
                    return;
                }
            }
        }
        throw new FleetError(403, TOTP, null, null);
    }

    @ExceptionHandler(WriteRateLimited.class)
    ResponseEntity<?> limited(WriteRateLimited limited, HttpServletRequest request) {
        return ResponseEntity.status(429).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .header("Retry-After", Integer.toString(limited.retryAfterSeconds())).body(problems.build(request, 429, null));
    }

    @ExceptionHandler(FleetError.class)
    ResponseEntity<?> problem(FleetError error, HttpServletRequest request) {
        List<FieldIssue> issues = error.field == null ? null : List.of(new FieldIssue(error.field, error.getMessage()));
        return problems.response(request, error.status, error.code, issues);
    }
}
