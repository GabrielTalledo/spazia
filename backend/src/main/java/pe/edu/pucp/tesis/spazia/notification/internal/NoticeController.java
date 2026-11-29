package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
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
    private static final String HELD = "pending_approval";
    private static final Set<String> FIELDS = Set.of("kind", "title", "body", "status", "published_at", "expires_at", "notice_id",
            "audience", "send_email", "template_id", "variables");

    private final SpaceAccessPolicy policy;
    private final JdbcClient jdbc;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final NoticePublisher publisher;
    private final NoticeViews views;
    private final NoticeTemplates templates;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    NoticeController(SpaceAccessPolicy policy, JdbcClient jdbc, ProblemFactory problems, ApplicationEventPublisher events, Clock clock,
                     NoticePublisher publisher, NoticeViews views, NoticeTemplates templates, TransactionTemplate tx, JsonMapper json) {
        this.publisher = publisher;
        this.views = views;
        this.templates = templates;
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
        if (status != null && !STATUSES.contains(status) && !HELD.equals(status)) {
            return problems.response(request, 400, List.of(new FieldIssue("status", "Elige borrador, publicado o archivado.")));
        }
        boolean staff = policy.check(space, STAFF) == SpaceAccessPolicy.Decision.ALLOWED;
        UUID me = InboxController.actor().map(x -> x.userId()).orElse(null);
        String sql = "SELECT " + NoticeViews.COLUMNS + " FROM notice n WHERE space_id = :space"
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
        return ResponseEntity.ok(views.withDelivery(query.query((rs, i) -> views.row(rs, staff)).list(), staff));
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
        UUID template = body.hasNonNull("template_id") ? NoticeTemplates.id(body.path("template_id")) : null;
        NoticeTemplates.Draft draft = templates.draft(space, template, TemplateVariables.values(body.path("variables")));
        String title = draft.title() == null ? body.path("title").asString("").trim() : draft.title();
        String text = draft.body() == null ? body.path("body").asString("").trim() : draft.body();
        UUID id = UUID.randomUUID();
        String status = body.path("status").asString("draft");
        Instant now = clock.instant();
        UUID actor = InboxController.actor().map(a -> a.userId()).orElse(null);
        NoticePublisher.Result sent = tx.execute(s -> {
            jdbc.sql("""
                    INSERT INTO notice (notice_id, space_id, kind, title, body, status, published_at, expires_at, audience_kind,
                                        audience_from, audience_to, send_email, message_template_id, variables, origin)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), 'manual')
                    """)
                    .params(id, space, body.path("kind").asString(), title, text, status,
                            ts("published".equals(status) ? now : null), ts(instant(body.path("expires_at"))),
                            audience == null ? null : audience.kind(), ts(audience == null ? null : audience.from()),
                            ts(audience == null ? null : audience.to()), sendEmail, template,
                            stored(draft.variables()))
                    .update();
            return "published".equals(status) ? publisher.publish(space, id, actor, now) : null;
        });
        if (sent == null) {
            audit("notice.created", space, id, Map.of("status", status, "kind", body.path("kind").asString()));
        } else {
            auditPublication(space, id, sent);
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
        if (HELD.equals(current.get("status"))) {
            return problems.response(request, 409, "notice_pending_approval",
                    List.of(new FieldIssue("status", "El aviso espera aprobación y no se puede cambiar.")));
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
        NoticeTemplates.Draft draft = !sent && (body.has("template_id") || body.has("variables"))
                ? templates.change(space, body, current) : null;
        String status = text(body, "status", current);
        boolean publishing = "published".equals(status) && !sent;
        Instant expires = body.has("expires_at") ? instant(body.path("expires_at")) : parse((String) current.get("expires_at"));
        UUID actor = InboxController.actor().map(a -> a.userId()).orElse(null);
        NoticePublisher.Result result = tx.execute(s -> {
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
            if (draft != null) {
                jdbc.sql("UPDATE notice SET message_template_id = ?, variables = CAST(? AS jsonb) WHERE space_id = ? AND notice_id = ?")
                        .params(draft.template(), stored(draft.variables()), space, id).update();
            }
            String title = draft == null || draft.title() == null ? text(body, "title", current) : draft.title();
            String content = draft == null || draft.body() == null ? text(body, "body", current) : draft.body();
            jdbc.sql("""
                    UPDATE notice SET kind = ?, title = ?, body = ?, status = ?, published_at = COALESCE(published_at, ?), expires_at = ?
                    WHERE space_id = ? AND notice_id = ?
                    """).params(text(body, "kind", current), title, content, status,
                    ts(publishing ? clock.instant() : null), ts(expires), space, id).update();
            return publishing ? publisher.publish(space, id, actor, clock.instant()) : null;
        });
        if (result == null) {
            audit("notice.updated", space, id, Map.of("status", status));
        } else {
            auditPublication(space, id, result);
        }
        return find(space, id).orElseThrow();
    }

    private void auditPublication(UUID space, UUID id, NoticePublisher.Result result) {
        audit(result.held() ? "notice.approval_requested" : "notice.published", space, id,
                Map.of("status", result.held() ? HELD : "published", "recipient_count", result.recipients()));
    }

    private String stored(Map<String, String> variables) {
        return variables.isEmpty() ? null : json.writeValueAsString(variables);
    }

    private static void requireAudience(boolean sendEmail, boolean hasAudience) {
        if (sendEmail && !hasAudience) {
            throw new NoticeInput.Invalid(400, "email_requires_audience", "audience", "Para enviar correo elige a quién va dirigido.");
        }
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
        return jdbc.sql("SELECT " + NoticeViews.COLUMNS + " FROM notice WHERE space_id = ? AND notice_id = ?").param(space).param(id)
                .query((rs, i) -> views.row(rs, true)).optional().map(n -> views.withDelivery(List.of(n), true).getFirst());
    }

    private void audit(String action, UUID space, UUID id, Map<String, Object> detail) {
        UUID actor = InboxController.actor().map(a -> a.userId()).orElse(null);
        events.publishEvent(new AuditRequested(action, "notice", id, space, actor, detail));
    }
}
