package pe.edu.pucp.tesis.spazia.space.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.UserNames;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.ZoneSetPublished;
import pe.edu.pucp.tesis.spazia.space.ZoneTargets;
import tools.jackson.databind.JsonNode;

/**
 * FE-50 y FE-66 (SD-02, ADR-0024 P1): zonas de conteo en píxeles de la imagen de la cámara. Cada cambio publica una versión nueva del
 * conjunto con filas nuevas, así los conteos pasados conservan su geometría; solo {@code admin} publica (DLT-017) y {@code operator}
 * lee. Publicar emite {@link ZoneSetPublished} para que devices lleve las zonas al nodo por el Shadow {@code zones}.
 */
@RestController
class ZoneController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final int PAGE = 20;

    private final JdbcZoneCatalog catalog;
    private final SpaceCaller caller;
    private final ProblemFactory problems;
    private final SpaceAudit audit;
    private final ObjectProvider<ZoneTargets> targets;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final UserNames names;

    ZoneController(JdbcZoneCatalog catalog, SpaceCaller caller, ProblemFactory problems, SpaceAudit audit,
                   ObjectProvider<ZoneTargets> targets, ApplicationEventPublisher events, Clock clock,
                   UserNames names) {
        this.names = names;
        this.catalog = catalog;
        this.caller = caller;
        this.problems = problems;
        this.audit = audit;
        this.targets = targets;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/zones")
    @Transactional(readOnly = true)
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return ResponseEntity.ok(views(catalog.active(spaceId)));
    }

    @GetMapping("/api/v1/spaces/{space_id}/zones/versions")
    @Transactional(readOnly = true)
    ResponseEntity<?> versions(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "cursor", required = false) String cursor,
                               HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (cursor != null && !cursor.matches("^[1-9]\\d{0,8}$")) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido; vuelve a la primera página.")));
        }
        List<Integer> page = catalog.versions(spaceId, cursor == null ? Integer.MAX_VALUE : Integer.parseInt(cursor), PAGE + 1);
        boolean more = page.size() > PAGE;
        List<Integer> shown = more ? page.subList(0, PAGE) : page;
        List<Map<String, Object>> items = new ArrayList<>();
        if (!shown.isEmpty()) {
            JdbcZoneCatalog.bySet(catalog.rows(spaceId, shown.getLast(), shown.getFirst())).forEach((v, rows) -> items.add(set(v, rows)));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("next_cursor", more ? String.valueOf(shown.getLast()) : null);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/api/v1/spaces/{space_id}/zones")
    @Transactional
    ResponseEntity<?> createVersion(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = caller.authorize(spaceId, STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!"admin".equals(caller.role())) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = ZoneSetRules.shape(body);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        int width = body.get("image_width_px").asInt();
        List<FieldIssue> outside = ZoneSetRules.outside(body.get("zones"), width);
        if (!outside.isEmpty()) {
            return problems.response(request, 422, outside);
        }
        UUID nodeId = body.hasNonNull("node_id") ? UUID.fromString(body.get("node_id").asString()) : null;
        Optional<ResponseEntity<?>> target = checkTarget(spaceId, nodeId, request);
        if (target.isPresent()) {
            return target.get();
        }
        List<JdbcZoneCatalog.Draft> drafts = new ArrayList<>();
        body.get("zones").forEach(z -> drafts.add(new JdbcZoneCatalog.Draft(z.get("name").asString(), z.get("polygon_px"),
                z.get("active").asBoolean())));
        int version = catalog.publish(spaceId, drafts, width, caller.userId());
        events.publishEvent(new ZoneSetPublished(spaceId, version, width, nodeId, clock.instant()));
        audit.user("zone.set_published", "space", spaceId, spaceId, caller.userId(), Map.of("version", version, "zones", drafts.size()));
        return ResponseEntity.status(201).body(set(version, catalog.rows(spaceId, version, version)));
    }

    /** Con nodo indicado: 404 si no es del espacio (DLT-037 c) y 409 si no cuenta; sin el puerto de devices no se puede confirmar. */
    private Optional<ResponseEntity<?>> checkTarget(UUID spaceId, UUID nodeId, HttpServletRequest request) {
        if (nodeId == null) {
            return Optional.empty();
        }
        ZoneTargets.Target target = targets.stream().findFirst().map(t -> t.check(spaceId, nodeId)).orElse(ZoneTargets.Target.NO_COUNTING);
        return switch (target) {
            case READY -> Optional.empty();
            case UNKNOWN -> Optional.of(problems.response(request, 404, null));
            case NO_COUNTING -> Optional.of(problems.response(request, 409, List.of(new FieldIssue("node_id",
                    "El nodo no tiene el conteo de personas activo; actívalo antes de publicar las zonas."))));
        };
    }

    private Map<String, Object> set(int version, List<JdbcZoneCatalog.Row> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", version);
        m.put("zones", views(rows));
        m.put("created_at", rows.isEmpty() ? null : rows.getFirst().createdAt().toString());
        return m;
    }

    private List<Map<String, Object>> views(List<JdbcZoneCatalog.Row> rows) {
        Map<UUID, String> authors = names.displayNames(rows.stream().map(JdbcZoneCatalog.Row::createdBy).filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return rows.stream().map(r -> view(r, r.createdBy() == null ? null : authors.get(r.createdBy()))).toList();
    }

    private static Map<String, Object> view(JdbcZoneCatalog.Row r, String author) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("zone_id", r.zoneId());
        m.put("name", r.name());
        m.put("version", r.version());
        m.put("polygon_px", r.polygonPx());
        m.put("active", r.active());
        m.put("created_at", r.createdAt().toString());
        if (author != null) {
            m.put("created_by_name", author);
        }
        return m;
    }

    static final class ZoneSetRules {

        static final int MAX_ZONES = 20;
        static final int MAX_VERTICES = 32;
        private static final Set<String> FIELDS = Set.of("zones", "image_width_px", "node_id");
        private static final Set<String> ZONE_FIELDS = Set.of("name", "polygon_px", "active");
        private static final Pattern NAME = Pattern.compile("^[a-z0-9_-]{1,40}$");

        private ZoneSetRules() {
        }

        static List<FieldIssue> shape(JsonNode b) {
            if (b == null || !b.isObject()) {
                return List.of(new FieldIssue("body", "El cuerpo debe ser un objeto."));
            }
            List<FieldIssue> issues = new ArrayList<>();
            b.propertyNames().forEach(k -> {
                if (!FIELDS.contains(k)) {
                    issues.add(new FieldIssue(k, "Este campo no se admite."));
                }
            });
            JsonNode w = b.get("image_width_px");
            if (w == null || !w.isInt() || w.asInt() < 160 || w.asInt() > 320) {
                issues.add(new FieldIssue("image_width_px", "El ancho de la imagen debe estar entre 160 y 320 píxeles."));
            }
            if (b.hasNonNull("node_id") && !uuid(b.get("node_id"))) {
                issues.add(new FieldIssue("node_id", "Elige un nodo válido."));
            }
            JsonNode zones = b.get("zones");
            if (zones == null || !zones.isArray() || zones.isEmpty() || zones.size() > MAX_ZONES) {
                issues.add(new FieldIssue("zones", "Define entre 1 y " + MAX_ZONES + " zonas."));
                return issues;
            }
            Set<String> names = new HashSet<>();
            for (int i = 0; i < zones.size(); i++) {
                zone(zones.get(i), "zones/" + i, names, issues);
            }
            return issues;
        }

        private static void zone(JsonNode z, String at, Set<String> names, List<FieldIssue> issues) {
            if (!z.isObject() || z.propertyNames().stream().anyMatch(k -> !ZONE_FIELDS.contains(k)) || !z.path("active").isBoolean()) {
                issues.add(new FieldIssue(at, "Cada zona lleva solo nombre, vértices y si está activa."));
                return;
            }
            if (!z.path("name").isString() || !NAME.matcher(z.get("name").asString()).matches() || !names.add(z.get("name").asString())) {
                issues.add(new FieldIssue(at + "/name", "Usa un nombre único de 1 a 40 letras minúsculas, números, guiones o guiones bajos."));
            }
            JsonNode poly = z.get("polygon_px");
            boolean pairs = poly != null && poly.isArray() && poly.size() >= 3 && poly.size() <= MAX_VERTICES;
            for (int j = 0; pairs && j < poly.size(); j++) {
                JsonNode p = poly.get(j);
                pairs = p.isArray() && p.size() == 2 && p.get(0).isInt() && p.get(1).isInt();
            }
            if (!pairs) {
                issues.add(new FieldIssue(at + "/polygon_px", "La zona necesita entre 3 y " + MAX_VERTICES + " vértices [x, y] enteros."));
            }
        }

        static List<FieldIssue> outside(JsonNode zones, int width) {
            List<FieldIssue> issues = new ArrayList<>();
            for (int i = 0; i < zones.size(); i++) {
                for (JsonNode p : zones.get(i).get("polygon_px")) {
                    int x = p.get(0).asInt();
                    int y = p.get(1).asInt();
                    if (x < 0 || x > width || y < 0 || y > width) {
                        issues.add(new FieldIssue("zones/" + i + "/polygon_px",
                                "Cada vértice debe quedar dentro de la imagen, de 0 a " + width + " píxeles."));
                        break;
                    }
                }
            }
            return issues;
        }

        private static boolean uuid(JsonNode n) {
            try {
                UUID.fromString(n.asString(""));
                return true;
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }
}
