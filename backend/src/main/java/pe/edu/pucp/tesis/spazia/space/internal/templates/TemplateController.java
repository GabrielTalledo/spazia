package pe.edu.pucp.tesis.spazia.space.internal.templates;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plantillas por tipo de espacio (FE-81, RF-27, NE-11; SPEC-030 R5 a R7): solo {@code admin}, en toda la plataforma. Cada edición sube
 * la versión y nunca toca espacios ya creados (estos guardaron su copia); una plantilla archivada no se edita ni se usa.
 */
@RestController
@RequestMapping("/api/v1/space-templates")
class TemplateController {

    private static final Set<String> KINDS = Set.of("slab_or_court", "park", "green_area_tables", "esplanade", "event_space");
    private static final Set<String> STATUSES = Set.of("active", "archived");
    private static final Set<String> CREATE = Set.of("name", "template_kind", "description", "status", "profile");
    private static final Set<String> PATCH = Set.of("name", "description", "status", "profile");

    private final TemplateStore store;
    private final TemplateWriteLimit limit;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final Clock clock;

    TemplateController(TemplateStore store, TemplateWriteLimit limit, ProblemFactory problems, ApplicationEventPublisher events,
                       JsonMapper json, Clock clock) {
        this.store = store;
        this.limit = limit;
        this.problems = problems;
        this.events = events;
        this.json = json;
        this.clock = clock;
    }

    @GetMapping
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@RequestParam(required = false) String status, HttpServletRequest request) {
        if (!admin()) {
            return problems.response(request, 403, null);
        }
        if (status != null && !STATUSES.contains(status)) {
            return problems.response(request, 400, List.of(new FieldIssue("status", "Usa activa o archivada.")));
        }
        return ResponseEntity.ok(store.list(status).stream().map(this::view).toList());
    }

    @GetMapping("/{template_id}")
    @Transactional(readOnly = true)
    ResponseEntity<?> get(@PathVariable("template_id") UUID templateId, HttpServletRequest request) {
        if (!admin()) {
            return problems.response(request, 403, null);
        }
        return store.find(templateId).<ResponseEntity<?>>map(r -> ResponseEntity.ok(view(r)))
                .orElseGet(() -> problems.response(request, 404, null));
    }

    @PostMapping
    @Transactional
    ResponseEntity<?> create(@RequestBody JsonNode body, HttpServletRequest request) {
        ResponseEntity<?> denied = gate(request);
        if (denied != null) {
            return denied;
        }
        List<FieldIssue> issues = fields(body, CREATE, true);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<FieldIssue> profile = TemplateProfileRules.validate(body.get("profile"), store.catalogCodes());
        if (!profile.isEmpty()) {
            return problems.response(request, 422, profile);
        }
        TemplateStore.Row row = new TemplateStore.Row(UUID.randomUUID(), body.get("name").asString().strip(),
                body.get("template_kind").asString(), description(body.get("description")), body.get("profile").toString(), 1,
                body.has("status") ? body.get("status").asString() : "active", false, clock.instant());
        try {
            store.insert(row, actorId());
        } catch (DuplicateKeyException e) {
            return nameTaken(request);
        }
        audit("space.template_created", row.templateId(), Map.of("template_kind", row.templateKind()));
        return ResponseEntity.status(201).body(view(store.find(row.templateId()).orElseThrow()));
    }

    @PatchMapping("/{template_id}")
    @Transactional
    ResponseEntity<?> update(@PathVariable("template_id") UUID templateId, @RequestBody JsonNode body, HttpServletRequest request) {
        ResponseEntity<?> denied = gate(request);
        if (denied != null) {
            return denied;
        }
        List<FieldIssue> issues = fields(body, PATCH, false);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        TemplateStore.Row old = store.lock(templateId).orElse(null);
        if (old == null) {
            return problems.response(request, 404, null);
        }
        if ("archived".equals(old.status())) {
            return archived(request);
        }
        if (body.has("profile")) {
            List<FieldIssue> profile = TemplateProfileRules.validate(body.get("profile"), store.catalogCodes());
            if (!profile.isEmpty()) {
                return problems.response(request, 422, profile);
            }
        }
        TemplateStore.Row row = new TemplateStore.Row(templateId, body.has("name") ? body.get("name").asString().strip() : old.name(),
                old.templateKind(), body.has("description") ? description(body.get("description")) : old.description(),
                body.has("profile") ? body.get("profile").toString() : old.profile(), old.version(),
                body.has("status") ? body.get("status").asString() : old.status(), old.system(), old.updatedAt());
        try {
            if (!store.update(row, actorId())) {
                return archived(request);
            }
        } catch (DuplicateKeyException e) {
            return nameTaken(request);
        }
        audit("space.template_updated", templateId, Map.of("version", old.version() + 1, "status", row.status()));
        return ResponseEntity.ok(view(store.find(templateId).orElseThrow()));
    }

    private ResponseEntity<?> archived(HttpServletRequest request) {
        return problems.response(request, 409, "template_archived",
                List.of(new FieldIssue("status", "La plantilla está archivada; crea una nueva.")));
    }

    /** Rol y ritmo de escritura; nulo si puede seguir. */
    private ResponseEntity<?> gate(HttpServletRequest request) {
        if (!admin()) {
            return problems.response(request, 403, null);
        }
        long wait = limit.take(actorId());
        if (wait > 0) {
            ResponseEntity<?> tooMany = problems.response(request, 429, "rate_limited", null);
            return ResponseEntity.status(429).headers(tooMany.getHeaders()).header("Retry-After", Long.toString(wait))
                    .body(tooMany.getBody());
        }
        return null;
    }

    /** Forma del cuerpo (400): campos conocidos, nombre, tipo, descripción y estado. El perfil se valida aparte (422). */
    private static List<FieldIssue> fields(JsonNode b, Set<String> allowed, boolean create) {
        if (b == null || !b.isObject() || (!create && b.isEmpty())) {
            return List.of(new FieldIssue("body", create ? "El cuerpo debe ser un objeto." : "Indica al menos un cambio."));
        }
        List<FieldIssue> out = new ArrayList<>();
        for (String name : b.propertyNames()) {
            if (!allowed.contains(name)) {
                out.add(new FieldIssue(name, "Este campo no se admite."));
            }
        }
        if ((create || b.has("name")) && !(b.path("name").isString() && b.get("name").asString().strip().length() >= 1
                && b.get("name").asString().strip().length() <= 80)) {
            out.add(new FieldIssue("name", "El nombre debe tener entre 1 y 80 caracteres."));
        }
        if (create && !(b.path("template_kind").isString() && KINDS.contains(b.get("template_kind").asString()))) {
            out.add(new FieldIssue("template_kind", "Elige un tipo de plantilla válido."));
        }
        if (create && !b.has("profile")) {
            out.add(new FieldIssue("profile", "Falta el perfil de la plantilla."));
        }
        JsonNode d = b.get("description");
        if (d != null && !d.isNull() && !(d.isString() && d.asString().length() <= 500)) {
            out.add(new FieldIssue("description", "La descripción debe ser texto de hasta 500 caracteres."));
        }
        if (b.has("status") && !(b.get("status").isString() && STATUSES.contains(b.get("status").asString()))) {
            out.add(new FieldIssue("status", "Usa activa o archivada."));
        }
        return out;
    }

    private Map<String, Object> view(TemplateStore.Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("template_id", r.templateId());
        m.put("name", r.name());
        m.put("template_kind", r.templateKind());
        if (r.description() != null) {
            m.put("description", r.description());
        }
        m.put("version", r.version());
        m.put("status", r.status());
        m.put("system", r.system());
        m.put("profile", json.readTree(r.profile()));
        m.put("updated_at", r.updatedAt().toString());
        return m;
    }

    private ResponseEntity<?> nameTaken(HttpServletRequest request) {
        return problems.response(request, 409, "template_name_taken",
                List.of(new FieldIssue("name", "Ya existe una plantilla con ese nombre.")));
    }

    private void audit(String action, UUID templateId, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, "space_template", templateId, null, actorId(), detail));
    }

    private static String description(JsonNode d) {
        return d == null || d.isNull() ? null : d.asString();
    }

    private static boolean admin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch("ROLE_admin"::equals);
    }

    private static UUID actorId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor actor ? actor.userId() : new UUID(0, 0);
    }
}
