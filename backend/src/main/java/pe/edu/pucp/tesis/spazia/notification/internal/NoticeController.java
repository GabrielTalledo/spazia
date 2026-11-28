package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.json.JsonMapper;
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
    private static final Set<String> FIELDS = Set.of("kind", "title", "body", "status", "published_at", "expires_at", "notice_id",
            "audience", "send_email", "template_id", "variables");
    private static final String COLUMNS = "notice_id, kind, title, body, status, published_at, expires_at, audience_kind, "
            + "audience_from, audience_to, send_email, message_template_id, variables::text, origin";

    private final SpaceAccessPolicy policy;
    private final JdbcClient jdbc;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final NoticeAudiences audiences;
    private final NoticeDeliveryStats stats;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    NoticeController(SpaceAccessPolicy policy, JdbcClient jdbc, ProblemFactory problems, ApplicationEventPublisher events, Clock clock,
                     NoticeAudiences audiences, NoticeDeliveryStats stats, TransactionTemplate tx, JsonMapper json) {
        this.audiences = audiences;
        this.stats = stats;
        this.tx = tx;
        this.json = json;
        this.policy = policy;
        this.jdbc = jdbc;
        this.problems = problems;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/notices")
    ResponseEntity<?> list(@PathVariable("space_id") UUID space,
                           @RequestParam(name = "status", required = false) String status,
                           @RequestParam(name = "include_expired", defaultValue = "false") boolean includeExpired,
                           HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(space, ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (status != null && !STATUSES.contains(status)) {
            return problems.response(request, 400, List.of(new FieldIssue("status", "Elige borrador, publicado o archivado.")));
        }
        boolean staff = policy.check(space, STAFF) == SpaceAccessPolicy.Decision.ALLOWED;
        UUID me = InboxController.actor().map(x -> x.userId()).orElse(null);
        String sql = "SELECT " + COLUMNS + " FROM notice n WHERE space_id = :space"
                + " AND (CAST(:status AS text) IS NULL OR status = CAST(:status AS text))";
        if (!staff) {
            sql += " AND status = 'published' AND (audience_kind IS NULL OR EXISTS (SELECT 1 FROM notice_recipient r"
                    + " WHERE r.notice_id = n.notice_id AND r.app_user_id = CAST(:me AS uuid)))";
        }
        if (!staff || !includeExpired) {
            sql += " AND (status <> 'published' OR expires_at IS NULL OR expires_at > :now)";
        }
        var query = jdbc.sql(sql + " ORDER BY COALESCE(published_at, created_at) DESC, notice_id")
                .param("space", space).param("status", status);
        if (!staff) {
            query = query.param("me", me);
        }
        if (!staff || !includeExpired) {
            query = query.param("now", NotificationStore.utc(clock.instant()));
        }
        return ResponseEntity.ok(query.query((rs, i) -> view(rs, staff)).list());
    }

    @PostMapping("/api/v1/spaces/{space_id}/notices")
    ResponseEntity<?> create(@PathVariable("space_id") UUID space, @RequestBody(required = false) JsonNode body,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(space, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = validate(body, body == null || !body.hasNonNull("template_id"));
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        try {
            return ResponseEntity.status(201).body(insert(space, body));
        } catch (TemplateVariables.Invalid e) {
            return problems.response(request, 400, e.code(), e.issues());
        } catch (NoticeInput.Invalid e) {
            return problems.response(request, e.status(), e.code(), e.issues());
        }
    }

    private Map<String, Object> insert(UUID space, JsonNode body) {
        NoticeAudiences.Audience audience = body.hasNonNull("audience") ? NoticeInput.audience(body.path("audience")) : null;
        boolean sendEmail = body.path("send_email").asBoolean(false);
        requireAudience(sendEmail, audience != null);
        UUID template = body.hasNonNull("template_id") ? uuid(body.path("template_id").asString("")) : null;
        Map<String, String> variables = TemplateVariables.values(body.path("variables"));
        String title = body.path("title").asString("").trim();
        String text = body.path("body").asString("").trim();
        if (body.hasNonNull("template_id")) {
            String[] parts = template(space, template);
            title = limit(TemplateVariables.render(parts[0], variables), 120, "title");
            text = limit(TemplateVariables.render(parts[1], variables), 2000, "body");
        }
        UUID id = UUID.randomUUID();
        String status = body.path("status").asString("draft");
        Instant now = clock.instant();
        String finalTitle = title;
        String finalText = text;
        Integer recipients = tx.execute(s -> {
            jdbc.sql("""
                    INSERT INTO notice (notice_id, space_id, kind, title, body, status, published_at, expires_at, audience_kind,
                                        audience_from, audience_to, send_email, message_template_id, variables, origin)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), 'manual')
                    """)
                    .params(id, space, body.path("kind").asString(), finalTitle, finalText, status,
                            ts("published".equals(status) ? now : null), ts(instant(body.path("expires_at"))),
                            audience == null ? null : audience.kind(), ts(audience == null ? null : audience.from()),
                            ts(audience == null ? null : audience.to()), sendEmail, template,
                            variables.isEmpty() ? null : json.writeValueAsString(variables))
                    .update();
            return "published".equals(status) ? audiences.publish(space, id, now) : null;
        });
        if (recipients == null) {
            audit("notice.created", space, id, Map.of("status", status, "kind", body.path("kind").asString()));
        } else {
            audit("notice.published", space, id, Map.of("status", status, "recipient_count", recipients));
        }
        return find(space, id).orElseThrow();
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
        try {
            return ResponseEntity.ok(apply(space, id, body, current));
        } catch (TemplateVariables.Invalid e) {
            return problems.response(request, 400, e.code(), e.issues());
        } catch (NoticeInput.Invalid e) {
            return problems.response(request, e.status(), e.code(), e.issues());
        }
    }

    private Map<String, Object> apply(UUID space, UUID id, JsonNode body, Map<String, Object> current) {
        boolean sent = current.get("published_at") != null;
        if (sent && (body.has("audience") || body.has("send_email") || body.has("variables"))) {
            throw new NoticeInput.Invalid(409, "notice_already_sent", "audience", "El aviso ya se publicó; crea uno nuevo.");
        }
        String status = text(body, "status", current);
        boolean publishing = "published".equals(status) && !sent;
        Instant expires = body.has("expires_at") ? instant(body.path("expires_at")) : parse((String) current.get("expires_at"));
        Integer recipients = tx.execute(s -> {
            if (body.has("audience")) {
                NoticeAudiences.Audience a = body.path("audience").isNull() ? null : NoticeInput.audience(body.path("audience"));
                jdbc.sql("UPDATE notice SET audience_kind = ?, audience_from = ?, audience_to = ?, "
                                + "send_email = send_email AND ? WHERE space_id = ? AND notice_id = ?")
                        .params(a == null ? null : a.kind(), ts(a == null ? null : a.from()), ts(a == null ? null : a.to()), a != null,
                                space, id)
                        .update();
            }
            if (body.has("send_email")) {
                boolean send = body.path("send_email").asBoolean(false);
                requireAudience(send, find(space, id).orElseThrow().get("audience") != null);
                jdbc.sql("UPDATE notice SET send_email = ? WHERE space_id = ? AND notice_id = ?").params(send, space, id).update();
            }
            jdbc.sql("""
                    UPDATE notice SET kind = ?, title = ?, body = ?, status = ?, published_at = COALESCE(published_at, ?), expires_at = ?
                    WHERE space_id = ? AND notice_id = ?
                    """).params(text(body, "kind", current), text(body, "title", current), text(body, "body", current), status,
                    ts(publishing ? clock.instant() : null), ts(expires), space, id).update();
            return publishing ? audiences.publish(space, id, clock.instant()) : null;
        });
        if (recipients == null) {
            audit("notice.updated", space, id, Map.of("status", status));
        } else {
            audit("notice.published", space, id, Map.of("status", status, "recipient_count", recipients));
        }
        return find(space, id).orElseThrow();
    }

    private static void requireAudience(boolean sendEmail, boolean hasAudience) {
        if (sendEmail && !hasAudience) {
            throw new NoticeInput.Invalid(400, "email_requires_audience", "audience", "Para enviar correo elige a quién va dirigido.");
        }
    }

    private String[] template(UUID space, UUID id) {
        return jdbc.sql("SELECT title_template, body_template FROM message_template WHERE space_id = ? AND message_template_id = ?")
                .params(space, id).query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)}).optional()
                .orElseThrow(() -> new NoticeInput.Invalid(400, "unknown_template", "template_id", "La plantilla no existe."));
    }

    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            throw new NoticeInput.Invalid(400, "unknown_template", "template_id", "La plantilla no existe.");
        }
    }

    private static String limit(String value, int max, String field) {
        if (value.isBlank() || value.length() > max) {
            throw new NoticeInput.Invalid(400, "invalid_variable_value", field, "El texto resultante supera " + max + " caracteres.");
        }
        return value;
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
                .query((rs, i) -> view(rs, true)).optional();
    }

    /** Las métricas de entrega solo se exponen al personal y desde que el aviso deja de ser borrador (R7). */
    private Map<String, Object> view(ResultSet rs, boolean staff) throws SQLException {
        UUID id = rs.getObject(1, UUID.class);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notice_id", id);
        m.put("kind", rs.getString(2));
        m.put("title", rs.getString(3));
        m.put("body", rs.getString(4));
        m.put("status", rs.getString(5));
        m.put("published_at", iso(rs.getObject(6, OffsetDateTime.class)));
        m.put("expires_at", iso(rs.getObject(7, OffsetDateTime.class)));
        Map<String, Object> audience = null;
        if (rs.getString(8) != null) {
            audience = new LinkedHashMap<>();
            audience.put("kind", rs.getString(8));
            if (rs.getObject(9) != null) {
                audience.put("from", iso(rs.getObject(9, OffsetDateTime.class)));
                audience.put("to", iso(rs.getObject(10, OffsetDateTime.class)));
            }
        }
        m.put("audience", audience);
        m.put("send_email", rs.getBoolean(11));
        m.put("template_id", rs.getObject(12, UUID.class));
        m.put("variables", rs.getString(13) == null ? null : json.readTree(rs.getString(13)));
        m.put("origin", rs.getString(14));
        m.put("delivery", staff && rs.getObject(6) != null ? stats.of(id) : null);
        return m;
    }

    private static String iso(OffsetDateTime t) {
        return t == null ? null : t.withOffsetSameInstant(ZoneOffset.UTC).toString();
    }

    private void audit(String action, UUID space, UUID id, Map<String, Object> detail) {
        UUID actor = InboxController.actor().map(a -> a.userId()).orElse(null);
        events.publishEvent(new AuditRequested(action, "notice", id, space, actor, detail));
    }
}
