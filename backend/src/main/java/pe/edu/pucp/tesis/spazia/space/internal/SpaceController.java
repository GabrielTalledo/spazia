package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.SlugGenerator;
import pe.edu.pucp.tesis.spazia.space.SpaceArchived;
import pe.edu.pucp.tesis.spazia.space.SpaceCreatedFromTemplate;
import pe.edu.pucp.tesis.spazia.space.TemplateProfileRejected;
import pe.edu.pucp.tesis.spazia.space.api.SpaceTemplates;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-80, FE-106 (RNF-10, LG-03): alta por API sin cambiar código, ficha y edición del espacio; capacidad obligatoria (DLT-007),
 * estados borrador, activo y archivado. Cada espacio recibe un color de la paleta para la vista multiespacio (FE-98). Con
 * {@code template_id} (FE-81) manda el cuerpo y la plantilla aporta horario por omisión, variables, política y reglas (DPR-100 A14).
 */
@RestController
class SpaceController {

    private static final Set<String> READ = Set.of("user", "operator", "admin");
    private static final Set<String> ADMIN = Set.of("admin");
    private static final String[] PALETTE = {"#2563eb", "#16a34a", "#d97706", "#9333ea", "#0d9488", "#dc2626", "#4f46e5", "#65a30d"};
    private static final String DEFAULT_HOURS = "{\"mon\":[[\"06:00\",\"22:00\"]],\"tue\":[[\"06:00\",\"22:00\"]],"
            + "\"wed\":[[\"06:00\",\"22:00\"]],\"thu\":[[\"06:00\",\"22:00\"]],\"fri\":[[\"06:00\",\"22:00\"]],"
            + "\"sat\":[[\"06:00\",\"22:00\"]],\"sun\":[[\"06:00\",\"22:00\"]]}";

    private final SpaceStore store;
    private final SpaceCaller caller;
    private final SpaceAccessPolicy access;
    private final ProblemFactory problems;
    private final SpaceAudit audit;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final SpaceTemplates templates;
    private final SlugGenerator slugs = new SlugGenerator();

    SpaceController(SpaceStore store, SpaceCaller caller, SpaceAccessPolicy access, ProblemFactory problems, SpaceAudit audit,
                    ApplicationEventPublisher events, JsonMapper json, SpaceTemplates templates) {
        this.templates = templates;
        this.store = store;
        this.caller = caller;
        this.access = access;
        this.problems = problems;
        this.audit = audit;
        this.events = events;
        this.json = json;
    }

    /** Solo los espacios que el actor puede ver (INV-05): el administrador todos, el operador los asignados y activos, el usuario los activos. */
    @GetMapping("/api/v1/spaces")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        int size = limit == null ? 50 : limit;
        if (size < 1 || size > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño de página va de 1 a 100.")));
        }
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<SpaceStore.Row> visible = new ArrayList<>();
        boolean more = false;
        while (!more) {
            List<SpaceStore.Row> batch = store.page(after, size + 1);
            for (SpaceStore.Row r : batch) {
                after = new Cursor(r.createdAt(), r.spaceId());
                if (access.check(r.spaceId(), READ) == SpaceAccessPolicy.Decision.ALLOWED) {
                    visible.add(r);
                    if (visible.size() > size) {
                        more = true;
                        break;
                    }
                }
            }
            if (batch.size() < size + 1) {
                break;
            }
        }
        List<SpaceStore.Row> page = visible.size() > size ? visible.subList(0, size) : visible;
        SpaceStore.Row last = page.isEmpty() ? null : page.get(page.size() - 1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", page.stream().map(SpaceController::summary).toList());
        body.put("next_cursor", more && last != null ? new Cursor(last.createdAt(), last.spaceId()).encode() : null);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/spaces/{space_id}")
    @Transactional(readOnly = true)
    ResponseEntity<?> get(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, READ, request);
        return denied.isPresent() ? denied.get() : ResponseEntity.ok(view(store.find(spaceId).orElseThrow()));
    }

    @PostMapping("/api/v1/spaces")
    @Transactional
    ResponseEntity<?> create(@RequestBody JsonNode body, HttpServletRequest request) {
        if (!ADMIN.contains(caller.role())) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = SpaceRules.validate(body, true);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        JsonNode geo = body.get("boundary_geojson");
        boolean hasGeo = geo != null && !geo.isNull();
        if (hasGeo) {
            Polygons.Parsed parsed = Polygons.parse(geo);
            if (!parsed.ok()) {
                return problems.response(request, 422, List.of(new FieldIssue("boundary_geojson", boundaryMessage(parsed))));
            }
        }
        SpaceTemplates.TemplateView template = null;
        if (body.has("template_id")) {
            UUID templateId;
            try {
                templateId = UUID.fromString(body.get("template_id").asString(""));
            } catch (IllegalArgumentException e) {
                return problems.response(request, 400, List.of(new FieldIssue("template_id", "La plantilla no es válida.")));
            }
            template = templates.find(templateId).orElse(null);
            if (template == null) {
                return problems.response(request, 404, null);
            }
            if ("archived".equals(template.status())) {
                return problems.response(request, 409, "template_archived",
                        List.of(new FieldIssue("template_id", "La plantilla está archivada; elige otra.")));
            }
        }
        JsonNode profile = template == null ? null : json.readTree(template.profileJson());
        String name = body.get("name").asString().strip();
        if (store.nameTaken(name, null)) {
            return problems.response(request, 409, List.of(new FieldIssue("name", "Ya existe un espacio con ese nombre.")));
        }
        UUID id = UUID.randomUUID();
        JsonNode hours = body.has("opening_hours") ? body.get("opening_hours")
                : profile != null ? profile.get("opening_hours") : json.readTree(DEFAULT_HOURS);
        String color = PALETTE[(int) (store.count() % PALETTE.length)];
        for (int attempt = 0; ; attempt++) {
            try {
                store.insert(new SpaceStore.Row(id, name, slugs.next(), body.get("kind").asString(), body.get("capacity").asInt(),
                        body.get("timezone").asString(), hours, color, text(body.get("description")), hasGeo ? geo : null,
                        hasGeo ? 1 : 0, 0.4, 0.8, body.path("public_data_enabled").asBoolean(false),
                        body.has("status") ? body.get("status").asString() : "draft", null));
                break;
            } catch (DuplicateKeyException e) {
                if (attempt >= 4) {
                    throw e;
                }
            }
        }
        if (template == null) {
            store.enableTemplateVariables(id);
            audit.user("space.create", "space", id, id, caller.userId(), Map.of("kind", body.get("kind").asString()));
        } else {
            List<String> codes = new ArrayList<>();
            profile.get("variables").forEach(v -> codes.add(v.asString()));
            store.enableVariables(id, codes);
            store.linkTemplate(id, template.templateId(), template.version());
            audit.user("space.create", "space", id, id, caller.userId(), Map.of("kind", body.get("kind").asString(),
                    "template_id", template.templateId().toString(), "template_version", template.version()));
            try {
                events.publishEvent(new SpaceCreatedFromTemplate(id, template.templateId(), template.version(), template.profileJson(),
                        caller.userId()));
            } catch (TemplateProfileRejected e) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                return problems.response(request, 422, List.of(new FieldIssue(e.field(), e.getMessage())));
            }
        }
        return ResponseEntity.status(201).body(view(store.find(id).orElseThrow()));
    }

    @PatchMapping("/api/v1/spaces/{space_id}")
    @Transactional
    ResponseEntity<?> update(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = SpaceRules.validate(body, false);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        SpaceStore.Row old = store.find(spaceId).orElseThrow();
        String name = body.has("name") ? body.get("name").asString().strip() : old.name();
        String status = body.has("status") ? body.get("status").asString() : old.status();
        if ("archived".equals(old.status()) && !"archived".equals(status)) {
            return problems.response(request, 409, List.of(new FieldIssue("status", "Un espacio archivado no se reactiva.")));
        }
        if (!name.equalsIgnoreCase(old.name()) && store.nameTaken(name, spaceId)) {
            return problems.response(request, 409, List.of(new FieldIssue("name", "Ya existe un espacio con ese nombre.")));
        }
        store.update(new SpaceStore.Row(spaceId, name, old.slug(), body.has("kind") ? body.get("kind").asString() : old.kind(),
                body.has("capacity") ? body.get("capacity").asInt() : old.capacity(),
                body.has("timezone") ? body.get("timezone").asString() : old.timezone(),
                body.has("opening_hours") ? body.get("opening_hours") : old.openingHours(), old.color(),
                body.has("description") ? text(body.get("description")) : old.description(), old.boundary(), old.boundaryVersion(),
                old.occupancyLow(), old.occupancyHigh(),
                body.has("public_data_enabled") ? body.get("public_data_enabled").asBoolean() : old.publicData(), status, null));
        audit.user("space.update", "space", spaceId, spaceId, caller.userId(), Map.of("status", status));
        if ("archived".equals(status) && !"archived".equals(old.status())) {
            events.publishEvent(new SpaceArchived(spaceId));
        }
        return ResponseEntity.ok(view(store.find(spaceId).orElseThrow()));
    }

    static String boundaryMessage(Polygons.Parsed p) {
        return p.error() != null ? p.error() : "El contorno se cruza consigo mismo; corrige los vértices.";
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.asString();
    }

    static Map<String, Object> summary(SpaceStore.Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("space_id", r.spaceId());
        m.put("name", r.name());
        m.put("slug", r.slug());
        m.put("kind", r.kind());
        m.put("status", r.status());
        m.put("color", r.color());
        return m;
    }

    static Map<String, Object> view(SpaceStore.Row r) {
        Map<String, Object> m = summary(r);
        m.put("capacity", r.capacity());
        m.put("timezone", r.timezone());
        m.put("opening_hours", r.openingHours());
        m.put("description", r.description());
        m.put("boundary_geojson", r.boundary());
        m.put("occupancy_low", r.occupancyLow());
        m.put("occupancy_high", r.occupancyHigh());
        m.put("boundary_version", r.boundaryVersion());
        m.put("public_data_enabled", r.publicData());
        return m;
    }
}
