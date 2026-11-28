package pe.edu.pucp.tesis.spazia.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Espacios favoritos propios (FE-99, SPEC-021 R1 y R2): hasta 6, ordenados y solo entre los espacios que la persona puede ver
 * (INV-05, DLT-037). Actúa siempre sobre la persona de la sesión.
 */
@RestController
class FavoriteSpacesController {

    private static final int MAX = 6;
    private static final Set<String> ROLES = Set.of("user", "operator", "admin");
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private final IdentityAccess access;
    private final SpaceAccessPolicy spaces;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    FavoriteSpacesController(IdentityAccess access, SpaceAccessPolicy spaces, ProblemFactory problems, JdbcClient jdbc,
            TransactionTemplate tx) {
        this.access = access;
        this.spaces = spaces;
        this.problems = problems;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @GetMapping("/api/v1/me/favorite-spaces")
    ResponseEntity<?> getMyFavoriteSpaces(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "user", "operator", "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        return ResponseEntity.ok(list(access.actor().orElseThrow().userId()));
    }

    /** Reemplaza la lista completa; si un elemento no es válido o no es visible, no cambia nada. */
    @PutMapping("/api/v1/me/favorite-spaces")
    ResponseEntity<?> setMyFavoriteSpaces(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "user", "operator", "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        JsonNode ids = body.path("space_ids");
        if (!body.isObject() || body.size() != 1 || !ids.isArray()) {
            return invalid(request);
        }
        if (ids.size() > MAX) {
            return problems.response(request, 400, "too_many_favorites", null);
        }
        Set<UUID> chosen = new LinkedHashSet<>();
        for (JsonNode id : ids) {
            if (!id.isString() || !UUID_TEXT.matcher(id.asString()).matches()) {
                return invalid(request);
            }
            if (!chosen.add(UUID.fromString(id.asString()))) {
                return problems.response(request, 400, "duplicate_space", null);
            }
        }
        for (UUID space : chosen) {
            SpaceAccessPolicy.Decision decision = spaces.check(space, ROLES);
            if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
                return problems.response(request, decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
            }
        }
        UUID user = access.actor().orElseThrow().userId();
        replace(user, List.copyOf(chosen));
        return ResponseEntity.ok(list(user));
    }

    private ResponseEntity<?> invalid(HttpServletRequest request) {
        return problems.response(request, 400,
                List.of(new FieldIssue("space_ids", "Debe ser una lista de hasta 6 espacios distintos.")));
    }

    /** El bloqueo de la fila de la persona ordena dos reemplazos simultáneos y evita posiciones repetidas. */
    private void replace(UUID user, List<UUID> chosen) {
        tx.executeWithoutResult(s -> {
            jdbc.sql("SELECT 1 FROM app_user WHERE app_user_id = ? FOR NO KEY UPDATE").param(user).query(Integer.class).optional();
            jdbc.sql("DELETE FROM favorite_space WHERE app_user_id = ?").param(user).update();
            for (int i = 0; i < chosen.size(); i++) {
                jdbc.sql("INSERT INTO favorite_space (app_user_id, space_id, position) VALUES (?, ?, ?)")
                        .param(user).param(chosen.get(i)).param(i + 1).update();
            }
        });
    }

    /** Un favorito cuyo espacio dejó de ser visible se omite, sin borrarlo. */
    private Map<String, Object> list(UUID user) {
        List<Map<String, Object>> items = new ArrayList<>();
        jdbc.sql("""
                        SELECT f.space_id, s.name, f.position FROM favorite_space f JOIN space s ON s.space_id = f.space_id
                        WHERE f.app_user_id = ? ORDER BY f.position
                        """)
                .param(user)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("space_id", rs.getObject(1, UUID.class));
                    m.put("name", rs.getString(2));
                    m.put("position", rs.getInt(3));
                    return m;
                })
                .list().stream()
                .filter(m -> spaces.check((UUID) m.get("space_id"), ROLES) == SpaceAccessPolicy.Decision.ALLOWED)
                .forEach(items::add);
        return Map.of("items", items);
    }
}
