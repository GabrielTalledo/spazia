package pe.edu.pucp.tesis.spazia.operations.internal.assets;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardEndpoint;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardWriteLimit;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemInput;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Inventario de activos del espacio (FE-26; SPEC-030 R1 a R4): personal del espacio (INV-05, DLT-037), 30 escrituras por minuto
 * (DLT-028) y ficha con las tareas enlazadas de la más reciente a la más antigua (A13).
 */
@RestController
@RequestMapping("/api/v1/spaces/{space_id}/assets")
class AssetController extends BoardEndpoint {

    static final int PAGE = 50;
    private static final Set<String> KINDS = Set.of("furniture", "lighting", "sports_equipment", "water", "vegetation", "signage",
            "node", "other");
    private static final Set<String> STATUSES = Set.of("active", "out_of_service", "retired");
    private static final Set<String> FIELDS = Set.of("name", "kind", "serial", "installed_on", "location_note", "status");

    private final AssetStore store;
    private final AssetService service;
    private final BoardWriteLimit limit;

    AssetController(AssetStore store, AssetService service, BoardWriteLimit limit, SpaceAccessPolicy policy, ProblemFactory problems) {
        super(policy, problems);
        this.store = store;
        this.service = service;
        this.limit = limit;
    }

    @GetMapping
    Map<String, Object> list(@PathVariable("space_id") UUID spaceId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String kind, @RequestParam(required = false) String cursor) {
        require(spaceId, STAFF);
        List<AssetStore.Row> rows = store.page(spaceId, filter("status", status, STATUSES), filter("kind", kind, KINDS), after(cursor),
                PAGE + 1);
        boolean more = rows.size() > PAGE;
        List<AssetStore.Row> page = more ? rows.subList(0, PAGE) : rows;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", page.stream().map(AssetStore.Row::view).toList());
        m.put("next_cursor", more ? new Cursor(page.getLast().createdAt(), page.getLast().assetId()).encode() : null);
        return m;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        UUID actorId = actor().userId();
        limit.take(actorId);
        WorkItemInput.object(body, FIELDS);
        AssetStore.Row row = service.fresh(spaceId, WorkItemInput.text(body.get("name"), "name", 1, 120),
                oneOf("kind", body.get("kind"), KINDS), optionalText(body, "serial", 80),
                WorkItemInput.date(body.get("installed_on"), "installed_on"), optionalText(body, "location_note", 200),
                body.has("status") ? oneOf("status", body.get("status"), STATUSES) : "active");
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(row, actorId).view());
    }

    @GetMapping("/{asset_id}")
    Map<String, Object> detail(@PathVariable("space_id") UUID spaceId, @PathVariable("asset_id") UUID assetId) {
        require(spaceId, STAFF);
        AssetStore.Row row = store.find(spaceId, assetId).orElseThrow(BoardException::notFound);
        List<AssetStore.Link> links = store.workItems(spaceId, assetId);
        Map<String, Object> m = row.view();
        m.put("work_items", links.stream().map(AssetController::link).toList());
        m.put("closed_at", links.stream().map(AssetStore.Link::closedAt).filter(Objects::nonNull).max(Comparator.naturalOrder())
                .map(Instant::toString).orElse(null));
        return m;
    }

    @PatchMapping(path = "/{asset_id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Object> update(@PathVariable("space_id") UUID spaceId, @PathVariable("asset_id") UUID assetId,
            @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        UUID actorId = actor().userId();
        limit.take(actorId);
        WorkItemInput.object(body, FIELDS);
        if (body.isEmpty()) {
            throw BoardException.invalid("body", "Indica al menos un cambio.");
        }
        AssetStore.Row before = store.find(spaceId, assetId).orElseThrow(BoardException::notFound);
        LocalDate installed = body.has("installed_on") ? WorkItemInput.date(body.get("installed_on"), "installed_on")
                : before.installedOn();
        AssetStore.Row after = new AssetStore.Row(assetId, spaceId,
                body.has("name") ? WorkItemInput.text(body.get("name"), "name", 1, 120) : before.name(),
                body.has("kind") ? oneOf("kind", body.get("kind"), KINDS) : before.kind(),
                body.has("serial") ? optionalText(body, "serial", 80) : before.serial(), installed,
                body.has("location_note") ? optionalText(body, "location_note", 200) : before.locationNote(),
                body.has("status") ? oneOf("status", body.get("status"), STATUSES) : before.status(), before.createdAt(),
                before.updatedAt());
        return service.update(before, after, actorId).view();
    }

    private static Map<String, Object> link(AssetStore.Link l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("work_item_id", l.workItemId());
        m.put("title", l.title());
        m.put("status", l.status());
        m.put("closed_at", l.closedAt() == null ? null : l.closedAt().toString());
        return m;
    }

    /** Texto opcional: ausente, nulo o vacío tras recortar se guarda como nulo. */
    private static String optionalText(JsonNode body, String field, int max) {
        JsonNode node = body.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = WorkItemInput.text(node, field, 0, max);
        return value.isEmpty() ? null : value;
    }

    private static String oneOf(String field, JsonNode node, Set<String> values) {
        if (node == null || !node.isString() || !values.contains(node.asString())) {
            throw BoardException.invalid(field, "El valor no es válido.");
        }
        return node.asString();
    }

    private static String filter(String field, String value, Set<String> values) {
        if (value != null && !values.contains(value)) {
            throw BoardException.invalid(field, "El valor no es válido.");
        }
        return value;
    }

    private static Cursor after(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            return Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            throw BoardException.invalid("cursor", "El cursor no es válido.");
        }
    }
}
