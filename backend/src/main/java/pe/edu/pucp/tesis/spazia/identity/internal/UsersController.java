package pe.edu.pucp.tesis.spazia.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.LiveStreams;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Usuarios, roles y asignación a espacios (FE-83, SPEC-003 R10, R13, INV-05): solo {@code admin} con TOTP vigente. Cambiar el rol o
 * desactivar a una persona borra sus sesiones y cierra sus flujos en vivo; retirar un espacio a un operador cierra los flujos de ese
 * espacio. Todo intento de otro rol queda auditado y responde 403; nunca se deja al sistema sin un administrador activo.
 */
@RestController
class UsersController {

    private static final Set<String> ROLES = Set.of("user", "operator", "admin");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+$");

    private final IdentityAccess access;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SessionService sessions;
    private final LiveStreams streams;
    private final AuditTrail audit;

    UsersController(IdentityAccess access, ProblemFactory problems, JdbcClient jdbc, TransactionTemplate tx, SessionService sessions,
                    LiveStreams streams, AuditTrail audit) {
        this.access = access;
        this.problems = problems;
        this.jdbc = jdbc;
        this.tx = tx;
        this.sessions = sessions;
        this.streams = streams;
        this.audit = audit;
    }

    /** Solo {@code admin}; cualquier otro rol con sesión queda auditado (R13). */
    Optional<ResponseEntity<?>> adminOnly(HttpServletRequest request, String operation) {
        Optional<Actor> actor = access.actor();
        if (actor.isPresent() && !"admin".equals(actor.get().role()) && !SessionDirectory.TOTP_PENDING.equals(actor.get().role())) {
            audit.user("identity.access.denied", "app_user", actor.get().userId(), null, actor.get().userId(),
                    Map.of("operation", operation, "role", actor.get().role()));
        }
        return access.requireRole(request, "admin");
    }

    @GetMapping("/api/v1/users")
    ResponseEntity<?> listUsers(@RequestParam(name = "limit", defaultValue = "50") int limit,
                                @RequestParam(name = "cursor", required = false) String cursor, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = adminOnly(request, "listUsers");
        if (denied.isPresent()) {
            return denied.get();
        }
        if (limit < 1 || limit > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "Debe estar entre 1 y 100.")));
        }
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        record Row(Map<String, Object> body, Instant ts) {
        }
        List<Row> rows = new ArrayList<>(jdbc.sql("""
                SELECT app_user_id, email, display_name, role, status, is_test_account, created_at FROM app_user
                WHERE status <> 'anonymized' AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, app_user_id) > (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                ORDER BY created_at, app_user_id LIMIT :n
                """).param("ts", after == null ? null : OffsetDateTime.ofInstant(after.ts(), java.time.ZoneOffset.UTC))
                .param("id", after == null ? null : after.id()).param("n", limit + 1)
                .query((rs, i) -> new Row(userBody(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getBoolean(6)), rs.getObject(7, OffsetDateTime.class).toInstant())).list());
        String next = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            Row last = rows.get(limit - 1);
            next = new Cursor(last.ts(), (UUID) last.body().get("user_id")).encode();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows.stream().map(Row::body).toList());
        out.put("next_cursor", next);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/api/v1/users")
    ResponseEntity<?> createUser(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = adminOnly(request, "createUser");
        if (denied.isPresent()) {
            return denied.get();
        }
        denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = fields(body, Set.of("email", "display_name", "role", "status"));
        String email = body.path("email").asString("").trim().toLowerCase(Locale.ROOT);
        String name = body.path("display_name").asString("").trim();
        String role = body.path("role").asString("");
        if (!EMAIL.matcher(email).matches() || email.length() > 254) {
            issues.add(new FieldIssue("email", "Ingresa un correo válido."));
        }
        if (name.isEmpty() || name.length() > 120) {
            issues.add(new FieldIssue("display_name", "Ingresa un nombre de hasta 120 caracteres."));
        }
        if (!ROLES.contains(role)) {
            issues.add(new FieldIssue("role", "El rol debe ser usuario, operador o administrador."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID actor = access.actor().orElseThrow().userId();
        UUID id = UUID.randomUUID();
        Boolean created = tx.execute(s -> {
            if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM app_user WHERE email = ?)").param(email).query(Boolean.class).single()) {
                return false;
            }
            jdbc.sql("""
                    INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                    VALUES (:id, :iss, :email, :email, :name, '#0F766E', :role, 'active')
                    """).param("id", id).param("iss", LoginService.PREASSIGNED_ISSUER).param("email", email).param("name", name)
                    .param("role", role).update();
            audit.user("identity.user.created", "app_user", id, null, actor, Map.of("role", role, "origin", "admin"));
            return true;
        });
        return Boolean.TRUE.equals(created) ? ResponseEntity.status(HttpStatus.CREATED).body(userBody(id, email, name, role, "active", false))
                : problems.response(request, 409, "email_taken", null);
    }

    @PatchMapping("/api/v1/users/{user_id}")
    ResponseEntity<?> updateUser(@PathVariable("user_id") UUID userId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = adminOnly(request, "updateUser");
        if (denied.isPresent()) {
            return denied.get();
        }
        denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = fields(body, Set.of("email", "display_name", "role", "status"));
        if (body.has("role") && !ROLES.contains(body.path("role").asString(""))) {
            issues.add(new FieldIssue("role", "El rol debe ser usuario, operador o administrador."));
        }
        if (body.has("status") && !Set.of("active", "disabled").contains(body.path("status").asString(""))) {
            issues.add(new FieldIssue("status", "El estado debe ser activo o desactivado."));
        }
        if (body.has("display_name") && (body.path("display_name").asString("").isBlank() || body.path("display_name").asString("").length() > 120)) {
            issues.add(new FieldIssue("display_name", "Ingresa un nombre de hasta 120 caracteres."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID actor = access.actor().orElseThrow().userId();
        record Current(String email, String name, String role, String status, boolean test) {
        }
        Object[] result = tx.execute(s -> {
            Current cur = jdbc.sql("SELECT email, display_name, role, status, is_test_account FROM app_user WHERE app_user_id = ? FOR UPDATE")
                    .param(userId).query((rs, i) -> new Current(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5)))
                    .optional().orElse(null);
            if (cur == null || "anonymized".equals(cur.status())) {
                return new Object[] {404, null};
            }
            if (body.has("email") && !cur.email().equals(body.path("email").asString("").toLowerCase(Locale.ROOT))) {
                return new Object[] {400, new FieldIssue("email", "El correo no se puede cambiar.")};
            }
            String role = body.has("role") ? body.path("role").asString() : cur.role();
            String status = body.has("status") ? body.path("status").asString() : cur.status();
            String name = body.has("display_name") ? body.path("display_name").asString().trim() : cur.name();
            boolean losesAdmin = "admin".equals(cur.role()) && "active".equals(cur.status()) && (!"admin".equals(role) || !"active".equals(status));
            if (losesAdmin && jdbc.sql("SELECT count(*) FROM app_user WHERE role = 'admin' AND status = 'active'").query(Integer.class).single() <= 1) {
                return new Object[] {409, null};
            }
            jdbc.sql("UPDATE app_user SET role = :r, status = :s, display_name = :n, updated_at = now() WHERE app_user_id = :u")
                    .param("r", role).param("s", status).param("n", name).param("u", userId).update();
            boolean revoke = !role.equals(cur.role()) || ("disabled".equals(status) && !"disabled".equals(cur.status()));
            if (revoke) {
                sessions.deleteAll(userId);
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("role_from", cur.role());
            detail.put("role_to", role);
            detail.put("status_from", cur.status());
            detail.put("status_to", status);
            audit.user("identity.user.updated", "app_user", userId, null, actor, detail);
            return new Object[] {revoke ? 201 : 200, userBody(userId, cur.email(), name, role, status, cur.test())};
        });
        int code = (Integer) result[0];
        if (code == 404 || code == 409) {
            return problems.response(request, code, code == 409 ? "last_admin" : null, null);
        }
        if (code == 400) {
            return problems.response(request, 400, List.of((FieldIssue) result[1]));
        }
        if (code == 201) {
            streams.closeUser(userId);
        }
        return ResponseEntity.ok(result[1]);
    }

    @PutMapping("/api/v1/users/{user_id}/space-assignments")
    ResponseEntity<?> setSpaceAssignments(@PathVariable("user_id") UUID userId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = adminOnly(request, "setSpaceAssignments");
        if (denied.isPresent()) {
            return denied.get();
        }
        denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = fields(body, Set.of("space_ids"));
        Set<UUID> wanted = new java.util.LinkedHashSet<>();
        if (!body.path("space_ids").isArray()) {
            issues.add(new FieldIssue("space_ids", "Envía la lista de espacios."));
        } else {
            for (JsonNode n : body.path("space_ids")) {
                try {
                    wanted.add(UUID.fromString(n.asString("")));
                } catch (IllegalArgumentException e) {
                    issues.add(new FieldIssue("space_ids", "Cada espacio debe ser un identificador válido."));
                    break;
                }
            }
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID actor = access.actor().orElseThrow().userId();
        try {
            Object[] result = tx.execute(s -> {
                String role = jdbc.sql("SELECT role FROM app_user WHERE app_user_id = ? AND status <> 'anonymized' FOR UPDATE")
                        .param(userId).query(String.class).optional().orElse(null);
                if (role == null) {
                    return new Object[] {404, null};
                }
                if (!"operator".equals(role)) {
                    return new Object[] {400, null};
                }
                List<UUID> before = jdbc.sql("SELECT space_id FROM space_assignment WHERE app_user_id = ?").param(userId).query(UUID.class).list();
                jdbc.sql("DELETE FROM space_assignment WHERE app_user_id = ?").param(userId).update();
                for (UUID space : wanted) {
                    jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(userId).param(space).update();
                }
                List<UUID> removed = before.stream().filter(x -> !wanted.contains(x)).toList();
                audit.user("identity.assignments.set", "app_user", userId, null, actor,
                        Map.of("count", wanted.size(), "removed", removed.size()));
                return new Object[] {200, removed};
            });
            int code = (Integer) result[0];
            if (code == 404) {
                return problems.response(request, 404, null);
            }
            if (code == 400) {
                return problems.response(request, 400, List.of(new FieldIssue("space_ids", "Solo los operadores tienen espacios asignados.")));
            }
            @SuppressWarnings("unchecked")
            List<UUID> removed = (List<UUID>) result[1];
            removed.forEach(streams::closeSpace);
            return ResponseEntity.ok(Map.of("space_ids", wanted));
        } catch (DataIntegrityViolationException e) {
            return problems.response(request, 400, List.of(new FieldIssue("space_ids", "Alguno de los espacios no existe.")));
        }
    }

    /** Rechaza campos desconocidos del cuerpo (R9 de validación contra el esquema). */
    private static List<FieldIssue> fields(JsonNode body, Set<String> allowed) {
        List<FieldIssue> issues = new ArrayList<>();
        if (!body.isObject()) {
            issues.add(new FieldIssue("body", "El cuerpo debe ser un objeto."));
            return issues;
        }
        for (String name : body.propertyNames()) {
            if (!allowed.contains(name)) {
                issues.add(new FieldIssue(name, "Este campo no existe."));
            }
        }
        return issues;
    }

    private static Map<String, Object> userBody(UUID id, String email, String name, String role, String status, boolean test) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user_id", id);
        m.put("email", email);
        m.put("display_name", name);
        m.put("role", role);
        m.put("status", status);
        m.put("is_test_account", test);
        return m;
    }
}
