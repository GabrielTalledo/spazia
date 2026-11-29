package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Piezas comunes de las rutas de comunicación (FE-31, FE-34, FE-38, FE-37): ámbito por espacio (INV-05, DLT-037), errores RFC 9457 y
 * páginas con cursor.
 */
@Component
public class ApiSupport {

    public static final Set<String> STAFF = Set.of("operator", "admin");

    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    ApiSupport(SpaceAccessPolicy policy, ProblemFactory problems) {
        this.policy = policy;
        this.problems = problems;
    }

    public static Optional<Actor> actor() {
        return InboxController.actor();
    }

    /** Vacío si el actor puede operar el espacio; si no, el 404 (no visible) o el 403. */
    public Optional<ResponseEntity<?>> denied(UUID space, Set<String> roles, HttpServletRequest request) {
        return switch (policy.check(space, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problem(request, 404, null));
            case FORBIDDEN -> Optional.of(problem(request, 403, null));
        };
    }

    /** Vacío si la sesión tiene exactamente ese rol (rutas sin espacio). */
    public Optional<ResponseEntity<?>> requireRole(String role, HttpServletRequest request) {
        return actor().filter(a -> role.equals(a.role())).isPresent() ? Optional.empty() : Optional.of(problem(request, 403, null));
    }

    public ResponseEntity<?> problem(HttpServletRequest request, int status, String code) {
        return problems.response(request, status, code, List.of());
    }

    public ResponseEntity<?> invalid(HttpServletRequest request, String code, String field, String message) {
        return problems.response(request, 400, code, List.of(new FieldIssue(field, message)));
    }

    /**
     * Página {@code {items, next_cursor}}: {@code fetch} recibe el cursor decodificado (o nulo) y el tamaño más uno; {@code key} da el
     * instante e identificador que ordenan la lista.
     */
    public <T> ResponseEntity<?> page(String cursor, int limit, HttpServletRequest request, Fetch<T> fetch, Function<T, Cursor> key,
                                      Function<T, Object> view) {
        if (limit < 1 || limit > 100) {
            return invalid(request, null, "limit", "El tamaño de página debe estar entre 1 y 100.");
        }
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return invalid(request, null, "cursor", "El cursor no es válido.");
        }
        List<T> rows = fetch.rows(after == null ? null : after.ts(), after == null ? null : after.id(), limit + 1);
        String next = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            next = key.apply(rows.getLast()).encode();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", rows.stream().map(view).toList());
        body.put("next_cursor", next);
        return ResponseEntity.ok(body);
    }

    /** Consulta de una página posterior a {@code (beforeTs, beforeId)}, ambos nulos en la primera. */
    @FunctionalInterface
    public interface Fetch<T> {
        List<T> rows(Instant beforeTs, UUID beforeId, int size);
    }
}
