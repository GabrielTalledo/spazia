package pe.edu.pucp.tesis.spazia.booking.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Autorización y errores de las rutas de reservas (INV-05, DLT-037): persona y rol de la petición, decisión por espacio de
 * {@link SpaceAccessPolicy} y Problem RFC 9457 con el motivo estable {@code code} que el contrato prevé y {@link Problem} aún no lleva.
 */
@Component
public class BookingAccess {

    public static final Set<String> ALL = Set.of("user", "operator", "admin");
    public static final Set<String> STAFF = Set.of("operator", "admin");

    /** Persona de la petición; {@code role} es {@code none} si no hay sesión reconocida. */
    public record Caller(UUID userId, String role) {
    }

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    BookingAccess(SpaceAccessPolicy policy, ProblemFactory problems) {
        this.policy = policy;
        this.problems = problems;
    }

    public Caller caller() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return new Caller(null, "none");
        }
        Set<String> roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toSet());
        String role = roles.contains("ROLE_admin") ? "admin" : roles.contains("ROLE_operator") ? "operator"
                : roles.contains("ROLE_user") ? "user" : "none";
        return new Caller(auth.getPrincipal() instanceof Actor actor ? actor.userId() : null, role);
    }

    /** 404 si el espacio no es visible, 403 si está fuera de alcance; vacío si puede continuar. */
    public Optional<ResponseEntity<?>> check(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        return switch (policy.check(spaceId, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    /** Como {@link #check}, pero lanza y devuelve a la persona: lo usan las rutas cuyo error resuelve {@link BookingErrors}. */
    public Caller require(UUID spaceId, Set<String> roles) {
        switch (policy.check(spaceId, roles)) {
            case NOT_VISIBLE -> throw new BookingException(404, null, null);
            case FORBIDDEN -> throw new BookingException(403, null, null);
            case ALLOWED -> {
            }
        }
        return requireCaller();
    }

    /** Persona con sesión para las rutas propias ({@code /me}); 403 si la petición no identifica a nadie. */
    public Caller requireCaller() {
        Caller caller = caller();
        if (caller.userId() == null) {
            throw new BookingException(403, null, null);
        }
        return caller;
    }

    public ResponseEntity<?> problem(HttpServletRequest request, BookingException e) {
        Problem base = problems.build(request, e.status(), e.errors());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", base.type());
        body.put("title", base.title());
        body.put("status", base.status());
        if (e.getMessage() != null) {
            body.put("detail", e.getMessage());
        }
        body.put("correlation_id", base.correlationId());
        if (e.code() != null) {
            body.put("code", e.code());
        }
        if (!e.errors().isEmpty()) {
            body.put("errors", e.errors());
        }
        return ResponseEntity.status(e.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    public ResponseEntity<?> badRequest(HttpServletRequest request, List<FieldIssue> issues) {
        return problem(request, new BookingException(400, null, null, issues));
    }
}
