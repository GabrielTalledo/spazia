package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.databind.JsonNode;

/** Plantillas de mensaje por espacio para operador y administrador (SPEC-021 R6, FE-35). */
@RestController
class MessageTemplateController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> KINDS = Set.of("info", "closure", "maintenance", "event");
    private static final Map<String, Integer> FIELDS = Map.of("name", 80, "kind", 12, "title_template", 160, "body_template", 2400);
    private static final String SELECT = "SELECT message_template_id, name, kind, title_template, body_template, updated_at "
            + "FROM message_template WHERE space_id = ?";

    private final SpaceAccessPolicy policy;
    private final JdbcClient jdbc;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    MessageTemplateController(SpaceAccessPolicy policy, JdbcClient jdbc, ProblemFactory problems, ApplicationEventPublisher events,
                              Clock clock) {
        this.policy = policy;
        this.jdbc = jdbc;
        this.problems = problems;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/message-templates")
    ResponseEntity<?> list(@PathVariable("space_id") UUID space, HttpServletRequest request) {
        return guarded(space, request, () -> ResponseEntity.ok(Map.of("items",
                jdbc.sql(SELECT + " ORDER BY lower(name)").param(space).query((rs, i) -> view(rs)).list())));
    }

    @PostMapping("/api/v1/spaces/{space_id}/message-templates")
    ResponseEntity<?> create(@PathVariable("space_id") UUID space, @RequestBody JsonNode body, HttpServletRequest request) {
        return guarded(space, request, () -> {
            List<FieldIssue> issues = validate(body, true);
            if (!issues.isEmpty()) {
                return problems.response(request, 400, issues);
            }
            UUID id = UUID.randomUUID();
            String title = body.path("title_template").asString();
            String text = body.path("body_template").asString();
            String[] used = TemplateVariables.used(title, text).toArray(String[]::new);
            UUID actor = actor();
            jdbc.sql("""
                            INSERT INTO message_template (message_template_id, space_id, name, kind, title_template, body_template,
                                                          variables, created_by, created_at, updated_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """)
                    .params(id, space, body.path("name").asString().strip(), body.path("kind").asString(), title, text, used, actor,
                            NotificationStore.utc(clock.instant()), NotificationStore.utc(clock.instant()))
                    .update();
            audit("message_template.created", space, id);
            return ResponseEntity.status(201).body(find(space, id).orElseThrow());
        });
    }

    @PatchMapping("/api/v1/spaces/{space_id}/message-templates/{template_id}")
    ResponseEntity<?> update(@PathVariable("space_id") UUID space, @PathVariable("template_id") UUID id, @RequestBody JsonNode body,
                             HttpServletRequest request) {
        return guarded(space, request, () -> {
            Map<String, Object> current = find(space, id).orElse(null);
            if (current == null) {
                return problems.response(request, 404, null);
            }
            List<FieldIssue> issues = validate(body, false);
            if (!issues.isEmpty()) {
                return problems.response(request, 400, issues);
            }
            Map<String, String> next = new LinkedHashMap<>();
            FIELDS.keySet().forEach(f -> next.put(f, body.has(f) ? body.path(f).asString() : (String) current.get(f)));
            String[] used = TemplateVariables.used(next.get("title_template"), next.get("body_template")).toArray(String[]::new);
            jdbc.sql("""
                            UPDATE message_template SET name = ?, kind = ?, title_template = ?, body_template = ?, variables = ?,
                                   updated_at = ? WHERE space_id = ? AND message_template_id = ?
                            """)
                    .params(next.get("name").strip(), next.get("kind"), next.get("title_template"), next.get("body_template"), used,
                            NotificationStore.utc(clock.instant()), space, id)
                    .update();
            audit("message_template.updated", space, id);
            return ResponseEntity.ok(find(space, id).orElseThrow());
        });
    }

    @DeleteMapping("/api/v1/spaces/{space_id}/message-templates/{template_id}")
    ResponseEntity<?> delete(@PathVariable("space_id") UUID space, @PathVariable("template_id") UUID id, HttpServletRequest request) {
        return guarded(space, request, () -> {
            jdbc.sql("UPDATE notice SET message_template_id = NULL WHERE space_id = ? AND message_template_id = ?")
                    .params(space, id).update();
            if (jdbc.sql("DELETE FROM message_template WHERE space_id = ? AND message_template_id = ?").params(space, id).update() == 0) {
                return problems.response(request, 404, null);
            }
            audit("message_template.deleted", space, id);
            return ResponseEntity.noContent().build();
        });
    }

    @PostMapping("/api/v1/spaces/{space_id}/message-templates/{template_id}/render")
    ResponseEntity<?> render(@PathVariable("space_id") UUID space, @PathVariable("template_id") UUID id, @RequestBody JsonNode body,
                             HttpServletRequest request) {
        return guarded(space, request, () -> {
            Map<String, Object> t = find(space, id).orElse(null);
            if (t == null) {
                return problems.response(request, 404, null);
            }
            Map<String, String> values = TemplateVariables.values(body.path("variables"));
            return ResponseEntity.ok(Map.of("title", TemplateVariables.render((String) t.get("title_template"), values),
                    "body", TemplateVariables.render((String) t.get("body_template"), values)));
        });
    }

    private ResponseEntity<?> guarded(UUID space, HttpServletRequest request, Supplier<ResponseEntity<?>> action) {
        var decision = policy.check(space, STAFF);
        if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
            return problems.response(request, decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
        }
        try {
            return action.get();
        } catch (TemplateVariables.Invalid e) {
            return problems.response(request, 400, e.code(), e.issues());
        } catch (DuplicateKeyException e) {
            return problems.response(request, 409, "template_name_taken", List.of());
        }
    }

    private static List<FieldIssue> validate(JsonNode b, boolean full) {
        List<FieldIssue> issues = new ArrayList<>();
        if (b == null || !b.isObject() || b.isEmpty()) {
            return List.of(new FieldIssue("body", "Envía los datos de la plantilla."));
        }
        b.propertyNames().stream().filter(f -> !FIELDS.containsKey(f)).forEach(f -> issues.add(new FieldIssue(f, "Campo no admitido.")));
        FIELDS.forEach((f, max) -> {
            String v = b.has(f) ? b.path(f).asString("").strip() : null;
            if (v == null ? full : v.isEmpty() || v.length() > max || ("kind".equals(f) && !KINDS.contains(v))) {
                issues.add(new FieldIssue(f, "Revisa este dato."));
            }
        });
        return issues;
    }

    private Optional<Map<String, Object>> find(UUID space, UUID id) {
        return jdbc.sql(SELECT + " AND message_template_id = ?").params(space, id).query((rs, i) -> view(rs)).optional();
    }

    private static Map<String, Object> view(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("template_id", rs.getObject(1, UUID.class));
        m.put("name", rs.getString(2));
        m.put("kind", rs.getString(3));
        m.put("title_template", rs.getString(4));
        m.put("body_template", rs.getString(5));
        m.put("variables", TemplateVariables.used(rs.getString(4), rs.getString(5)));
        m.put("updated_at", rs.getObject(6, OffsetDateTime.class).toInstant().toString());
        return m;
    }

    private static UUID actor() {
        return InboxController.actor().map(a -> a.userId()).orElse(null);
    }

    private void audit(String action, UUID space, UUID id) {
        events.publishEvent(new AuditRequested(action, "message_template", id, space, actor(), Map.of()));
    }
}
