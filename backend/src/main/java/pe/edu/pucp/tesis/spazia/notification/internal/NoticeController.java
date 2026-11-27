package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Avisos del espacio (FE-36, contrato {@code /notices}): la persona usuaria ve solo los publicados y vigentes; operador y admin del
 * alcance los crean, editan, publican y archivan. La autorización por espacio la decide {@link SpaceAccessPolicy} (INV-05, DLT-037)
 * y cada cambio queda en la auditoría mediante el evento compartido.
 */
@RestController
class NoticeController {

    private static final Set<String> ALL = Set.of("user", "operator", "admin");
    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> KINDS = Set.of("info", "closure", "maintenance", "event");
    private static final Set<String> STATUSES = Set.of("draft", "published", "archived");
    private static final Set<String> FIELDS = Set.of("kind", "title", "body", "status", "published_at", "expires_at", "notice_id");
    private static final String COLUMNS = "notice_id, kind, title, body, status, published_at, expires_at";

    private final SpaceAccessPolicy policy;
    private final JdbcClient jdbc;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    NoticeController(SpaceAccessPolicy policy, JdbcClient jdbc, ProblemFactory problems, ApplicationEventPublisher events, Clock clock) {
        this.policy = policy;
        this.jdbc = jdbc;
        this.problems = problems;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/notices")
    ResponseEntity<?> list(@PathVariable("space_id") UUID space, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(space, ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        boolean staff = policy.check(space, STAFF) == SpaceAccessPolicy.Decision.ALLOWED;
        String where = staff ? "" : " AND status = 'published' AND (expires_at IS NULL OR expires_at > now())";
        List<Map<String, Object>> rows = jdbc.sql("SELECT " + COLUMNS + " FROM notice WHERE space_id = ?" + where
                + " ORDER BY COALESCE(published_at, created_at) DESC, notice_id").param(space)
                .query((rs, i) -> view(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, OffsetDateTime.class), rs.getObject(7, OffsetDateTime.class))).list();
        return ResponseEntity.ok(rows);
    }

    @PostMapping("/api/v1/spaces/{space_id}/notices")
    ResponseEntity<?> create(@PathVariable("space_id") UUID space, @RequestBody(required = false) JsonNode body,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(space, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = validate(body, true);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID id = UUID.randomUUID();
        String status = body.path("status").asString();
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO notice (notice_id, space_id, kind, title, body, status, published_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """).param(id).param(space).param(body.path("kind").asString()).param(body.path("title").asString().trim())
                .param(body.path("body").asString().trim()).param(status).param(ts("published".equals(status) ? now : null))
                .param(ts(instant(body.path("expires_at")))).update();
        audit("notice.created", space, id, Map.of("status", status, "kind", body.path("kind").asString()));
        return ResponseEntity.status(201).body(find(space, id).orElseThrow());
    }

    @PatchMapping("/api/v1/spaces/{space_id}/notices/{notice_id}")
    ResponseEntity<?> update(@PathVariable("space_id") UUID space, @PathVariable("notice_id") UUID id,
                             @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(space, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Map<String, Object> current = find(space, id).orElse(null);
        if (current == null) {
            return problems.response(request, 404, null);
        }
        List<FieldIssue> issues = validate(body, false);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        String status = text(body, "status", current);
        boolean publishing = "published".equals(status) && current.get("published_at") == null;
        Instant expires = body.has("expires_at") ? instant(body.path("expires_at")) : parse((String) current.get("expires_at"));
        jdbc.sql("""
                UPDATE notice SET kind = ?, title = ?, body = ?, status = ?, published_at = COALESCE(published_at, ?), expires_at = ?
                WHERE space_id = ? AND notice_id = ?
                """).param(text(body, "kind", current)).param(text(body, "title", current)).param(text(body, "body", current))
                .param(status).param(ts(publishing ? clock.instant() : null)).param(ts(expires)).param(space).param(id).update();
        audit("notice.updated", space, id, Map.of("status", status));
        return ResponseEntity.ok(find(space, id).orElseThrow());
    }

    private Optional<ResponseEntity<?>> check(UUID space, Set<String> roles, HttpServletRequest request) {
        return switch (policy.check(space, roles)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    private static List<FieldIssue> validate(JsonNode b, boolean full) {
        List<FieldIssue> issues = new ArrayList<>();
        if (b == null || !b.isObject()) {
            issues.add(new FieldIssue("body", "Envía el aviso como un objeto."));
            return issues;
        }
        b.propertyNames().stream().filter(f -> !FIELDS.contains(f)).forEach(f -> issues.add(new FieldIssue(f, "Campo no admitido.")));
        choice(b, "kind", KINDS, full, "Elige info, closure, maintenance o event.", issues);
        choice(b, "status", STATUSES, full, "Elige borrador, publicado o archivado.", issues);
        length(b, "title", 120, full, issues);
        length(b, "body", 2000, full, issues);
        if (b.has("expires_at") && !b.path("expires_at").isNull() && instant(b.path("expires_at")) == null) {
            issues.add(new FieldIssue("expires_at", "Indica una fecha y hora válidas."));
        }
        return issues;
    }

    private static void choice(JsonNode b, String f, Set<String> allowed, boolean required, String msg, List<FieldIssue> issues) {
        if (b.has(f) ? !allowed.contains(b.path(f).asString("")) : required) {
            issues.add(new FieldIssue(f, msg));
        }
    }

    private static void length(JsonNode b, String f, int max, boolean required, List<FieldIssue> issues) {
        String v = b.has(f) ? b.path(f).asString("").trim() : null;
        if (v == null ? required : v.isEmpty() || v.length() > max) {
            issues.add(new FieldIssue(f, "Escribe entre 1 y " + max + " caracteres."));
        }
    }

    private static String text(JsonNode b, String f, Map<String, Object> current) {
        return b.has(f) ? b.path(f).asString().trim() : (String) current.get(f);
    }

    private static Instant instant(JsonNode n) {
        return n.isMissingNode() || n.isNull() ? null : parse(n.asString(""));
    }

    private static Instant parse(String s) {
        try {
            return s == null ? null : OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private Optional<Map<String, Object>> find(UUID space, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM notice WHERE space_id = ? AND notice_id = ?").param(space).param(id)
                .query((rs, i) -> view(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, OffsetDateTime.class), rs.getObject(7, OffsetDateTime.class))).optional();
    }

    private static Map<String, Object> view(UUID id, String kind, String title, String body, String status, OffsetDateTime published,
                                            OffsetDateTime expires) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notice_id", id);
        m.put("kind", kind);
        m.put("title", title);
        m.put("body", body);
        m.put("status", status);
        m.put("published_at", published == null ? null : published.withOffsetSameInstant(ZoneOffset.UTC).toString());
        m.put("expires_at", expires == null ? null : expires.withOffsetSameInstant(ZoneOffset.UTC).toString());
        return m;
    }

    private void audit(String action, UUID space, UUID id, Map<String, Object> detail) {
        UUID actor = InboxController.actor().map(a -> a.userId()).orElse(null);
        events.publishEvent(new AuditRequested(action, "notice", id, space, actor, detail));
    }
}
