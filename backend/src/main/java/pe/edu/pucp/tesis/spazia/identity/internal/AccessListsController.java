package pe.edu.pucp.tesis.spazia.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Listas de acceso de la organización: dominios y correos permitidos (SD-11, DLT-027, DLT-028). Leer es de {@code admin}; agregar o
 * quitar exige además TOTP vigente (D-09) y queda auditado. Quitar una entrada no borra cuentas ya creadas.
 */
@RestController
class AccessListsController {

    private static final Pattern DOMAIN = Pattern.compile("^[a-z0-9.-]{3,253}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+$");

    private final IdentityAccess access;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;
    private final AuditTrail audit;

    AccessListsController(IdentityAccess access, ProblemFactory problems, JdbcClient jdbc, AuditTrail audit) {
        this.access = access;
        this.problems = problems;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @GetMapping("/api/v1/allowed-domains")
    ResponseEntity<?> listAllowedDomains(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        List<Map<String, Object>> items = jdbc.sql("SELECT domain, created_at FROM allowed_domain ORDER BY domain")
                .query((rs, i) -> domainBody(rs.getString(1), rs.getObject(2, OffsetDateTime.class))).list();
        return ResponseEntity.ok(Map.of("items", items));
    }

    @PostMapping("/api/v1/allowed-domains")
    ResponseEntity<?> addAllowedDomain(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        String domain = body.path("domain").asString("");
        if (!body.isObject() || body.size() != 1 || !DOMAIN.matcher(domain).matches()) {
            return problems.response(request, 400, List.of(new FieldIssue("domain", "Ingresa un dominio en minúsculas, por ejemplo pucp.edu.pe.")));
        }
        UUID actor = access.actor().orElseThrow().userId();
        jdbc.sql("INSERT INTO allowed_domain (domain, created_by) VALUES (?, ?) ON CONFLICT (domain) DO NOTHING").param(domain).param(actor).update();
        audit.user("identity.allowed_domain.added", "allowed_domain", null, null, actor, Map.of("domain", domain));
        OffsetDateTime at = jdbc.sql("SELECT created_at FROM allowed_domain WHERE domain = ?").param(domain)
                .query(OffsetDateTime.class).single();
        return ResponseEntity.status(HttpStatus.CREATED).body(domainBody(domain, at));
    }

    @DeleteMapping("/api/v1/allowed-domains/{domain}")
    ResponseEntity<?> removeAllowedDomain(@PathVariable("domain") String domain, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!DOMAIN.matcher(domain).matches()) {
            return problems.response(request, 400, List.of(new FieldIssue("domain", "El dominio no es válido.")));
        }
        UUID actor = access.actor().orElseThrow().userId();
        if (jdbc.sql("DELETE FROM allowed_domain WHERE domain = ?").param(domain).update() == 0) {
            return problems.response(request, 404, null);
        }
        audit.user("identity.allowed_domain.removed", "allowed_domain", null, null, actor, Map.of("domain", domain));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/allowed-emails")
    ResponseEntity<?> listAllowedEmails(@RequestParam(name = "limit", defaultValue = "50") int limit,
                                        @RequestParam(name = "cursor", required = false) String cursor, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        if (limit < 1 || limit > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "Debe estar entre 1 y 100.")));
        }
        String after = "";
        if (cursor != null) {
            try {
                after = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
            }
        }
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT allowed_email_id, email, note, created_at FROM allowed_email WHERE email > :after ORDER BY email LIMIT :n
                """).param("after", after).param("n", limit + 1).query((rs, i) -> emailBody(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), rs.getObject(4, OffsetDateTime.class))).list();
        String next = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    ((String) rows.get(limit - 1).get("email")).getBytes(StandardCharsets.UTF_8));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        out.put("next_cursor", next);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/api/v1/allowed-emails")
    ResponseEntity<?> addAllowedEmail(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        String email = body.path("email").asString("").trim().toLowerCase(Locale.ROOT);
        String note = body.has("note") ? body.path("note").asString("") : null;
        boolean unknown = !body.isObject() || body.propertyNames().stream().anyMatch(n -> !Set.of("email", "note").contains(n));
        if (unknown || !EMAIL.matcher(email).matches() || email.length() > 254 || (note != null && note.length() > 120)) {
            return problems.response(request, 400, List.of(new FieldIssue("email", "Ingresa un correo válido y una nota de hasta 120 caracteres.")));
        }
        UUID actor = access.actor().orElseThrow().userId();
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("INSERT INTO allowed_email (allowed_email_id, email, note, created_by) VALUES (?, ?, ?, ?)")
                    .param(id).param(email).param(note).param(actor).update();
        } catch (DuplicateKeyException e) {
            return problems.response(request, 409, "email_taken", null);
        }
        audit.user("identity.allowed_email.added", "allowed_email", id, null, actor, Map.of());
        OffsetDateTime at = jdbc.sql("SELECT created_at FROM allowed_email WHERE allowed_email_id = ?").param(id).query(OffsetDateTime.class).single();
        return ResponseEntity.status(HttpStatus.CREATED).body(emailBody(id, email, note, at));
    }

    @DeleteMapping("/api/v1/allowed-emails/{allowed_email_id}")
    ResponseEntity<?> removeAllowedEmail(@PathVariable("allowed_email_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireSensitiveAdmin(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        UUID actor = access.actor().orElseThrow().userId();
        if (jdbc.sql("DELETE FROM allowed_email WHERE allowed_email_id = ?").param(id).update() == 0) {
            return problems.response(request, 404, null);
        }
        audit.user("identity.allowed_email.removed", "allowed_email", id, null, actor, Map.of());
        return ResponseEntity.noContent().build();
    }

    private static Map<String, Object> domainBody(String domain, OffsetDateTime at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("domain", domain);
        m.put("created_at", at);
        return m;
    }

    private static Map<String, Object> emailBody(UUID id, String email, String note, OffsetDateTime at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowed_email_id", id);
        m.put("email", email);
        m.put("note", note);
        m.put("created_at", at);
        return m;
    }
}
