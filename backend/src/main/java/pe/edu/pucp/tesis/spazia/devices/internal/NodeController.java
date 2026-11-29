package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.ETags;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Directorio de nodos (decisión 8 del lote, DLT-037): {@code listNodes}, {@code getNode}, {@code registerNode}, {@code updateNode} y
 * {@code assignNode}. El {@code operator} solo ve los nodos asignados a sus espacios; el alta y los cambios son de {@code admin}.
 */
@RestController
class NodeController {

    private static final Set<String> STATUSES = Set.of("provisioned", "active", "maintenance", "retired");
    private static final Set<String> GROUPS = Set.of("canary", "general");
    private static final int DEFAULT_LIMIT = 50;

    private final NodeStore store;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    NodeController(NodeStore store, NodeAccess access, ProblemFactory problems, TransactionTemplate transaction, JsonMapper json) {
        this.json = json;
        this.store = store;
        this.access = access;
        this.problems = problems;
        this.transaction = transaction;
    }

    @GetMapping("/api/v1/nodes")
    ResponseEntity<?> list(@RequestParam(name = "space_id", required = false) UUID spaceId,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit,
                           @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño de página va de 1 a 100.")));
        }
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<NodeStore.Row> rows = store.list(spaceId, caller.admin() ? null : caller.userId(), after, size + 1);
        boolean more = rows.size() > size;
        List<NodeStore.Row> page = more ? rows.subList(0, size) : rows;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", page.stream().map(r -> view(r, caller)).toList());
        body.put("next_cursor", more ? new Cursor(page.get(size - 1).createdAt(), page.get(size - 1).nodeId()).encode() : null);
        return validated(body, ifNoneMatch);
    }

    /** Cuerpo con {@code ETag} del contenido: el sondeo con {@code If-None-Match} recibe 304 si nada cambió (R22). */
    private ResponseEntity<String> validated(Object body, String ifNoneMatch) {
        String text = json.writeValueAsString(body);
        return ETags.respond(text, ETags.of(text), ifNoneMatch);
    }

    @GetMapping("/api/v1/nodes/{node_id}")
    ResponseEntity<?> get(@PathVariable("node_id") UUID nodeId,
                          @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<NodeStore.Row> node = store.find(nodeId).filter(n -> access.visible(caller, n));
        return node.<ResponseEntity<?>>map(n -> validated(view(n, caller), ifNoneMatch)).orElseGet(() -> problems.response(request, 404, null));
    }

    @PostMapping("/api/v1/nodes")
    ResponseEntity<?> register(@RequestBody JsonNode body, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        if (!body.isObject()) {
            issues.add(new FieldIssue("body", "El cuerpo debe ser un objeto."));
        } else {
            if (!body.path("hardware_model").isString() || body.get("hardware_model").asString().isBlank()) {
                issues.add(new FieldIssue("hardware_model", "Indica el modelo de equipo."));
            }
            if (!body.path("has_camera").isBoolean()) {
                issues.add(new FieldIssue("has_camera", "Indica si el nodo tiene cámara."));
            }
            if (body.has("is_emulated") && !body.get("is_emulated").isBoolean()) {
                issues.add(new FieldIssue("is_emulated", "Indica con verdadero o falso si el nodo es emulado."));
            }
        }
        String name = displayName(body, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID nodeId = transaction.execute(s -> store.insert(body.get("hardware_model").asString().trim(),
                body.get("has_camera").asBoolean(), body.path("is_emulated").asBoolean(false), name));
        return ResponseEntity.status(201).body(view(store.find(nodeId).orElseThrow(), caller));
    }

    @PatchMapping("/api/v1/nodes/{node_id}")
    ResponseEntity<?> update(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        boolean hasStatus = body.has("status");
        boolean hasGroup = body.has("fleet_group");
        checkChanges(body, issues);
        String name = displayName(body, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        Optional<NodeStore.Row> node = store.find(nodeId);
        if (node.isEmpty()) {
            return problems.response(request, 404, null);
        }
        if (hasStatus && "retired".equals(node.get().status())) {
            return problems.response(request, 400, List.of(new FieldIssue("status", "El nodo está dado de baja.")));
        }
        transaction.executeWithoutResult(s -> {
            if (hasStatus) {
                store.updateStatus(nodeId, body.get("status").asString());
            }
            if (hasGroup) {
                store.updateFleetGroup(nodeId, body.get("fleet_group").asString());
            }
            if (body.has("display_name")) {
                store.updateDisplayName(nodeId, name);
            }
        });
        return ResponseEntity.ok(view(store.find(nodeId).orElseThrow(), caller));
    }

    /** Cambios admitidos por {@code updateNode}; retirar un nodo exige la baja, que revoca su certificado (SPEC-027 R1). */
    private static void checkChanges(JsonNode body, List<FieldIssue> issues) {
        boolean hasStatus = body.has("status");
        if (hasStatus && (!body.path("status").isString() || !STATUSES.contains(body.get("status").asString()))
                || !hasStatus && !body.has("display_name") && !body.has("fleet_group")) {
            issues.add(new FieldIssue("status", "Indica un estado, un nombre o un grupo válido."));
        } else if (hasStatus && "retired".equals(body.get("status").asString())) {
            issues.add(new FieldIssue("status", "Para retirar el nodo usa la baja, que revoca su certificado."));
        }
        if (body.has("fleet_group") && (!body.path("fleet_group").isString() || !GROUPS.contains(body.get("fleet_group").asString()))) {
            issues.add(new FieldIssue("fleet_group", "El grupo debe ser canary o general."));
        }
    }

    @PutMapping("/api/v1/nodes/{node_id}/assignment")
    ResponseEntity<?> assign(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        JsonNode space = body.get("space_id");
        UUID target;
        try {
            target = space == null || space.isNull() ? null : UUID.fromString(space.asString());
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("space_id", "El espacio debe ser un identificador válido.")));
        }
        if (space == null) {
            return problems.response(request, 400, List.of(new FieldIssue("space_id", "Indica el espacio o null para retirar la asignación.")));
        }
        Optional<NodeStore.Row> node = store.find(nodeId);
        if (node.isEmpty()) {
            return problems.response(request, 404, null);
        }
        if (target != null && !store.spaceExists(target)) {
            return problems.response(request, 400, List.of(new FieldIssue("space_id", "El espacio no existe.")));
        }
        if ("retired".equals(node.get().status()) && target != null) {
            return problems.response(request, 409, "node_retired", null);
        }
        try {
            Boolean conflict = transaction.execute(s -> reassign(nodeId, target));
            if (Boolean.TRUE.equals(conflict)) {
                return problems.response(request, 409, null);
            }
        } catch (DataIntegrityViolationException e) {
            return problems.response(request, 409, null);
        }
        return ResponseEntity.ok(view(store.find(nodeId).orElseThrow(), caller));
    }

    /** Nombre legible opcional de 1 a 80 caracteres; vacío o nulo lo borra. */
    private static String displayName(JsonNode body, List<FieldIssue> issues) {
        JsonNode n = body.path("display_name");
        if (!body.has("display_name") || n.isNull()) {
            return null;
        }
        String text = n.isString() ? n.asString().trim() : null;
        if (text == null || text.length() > 80) {
            issues.add(new FieldIssue("display_name", "El nombre debe ser un texto de hasta 80 caracteres."));
            return null;
        }
        return text.isEmpty() ? null : text;
    }

    /** Cierra la asignación vigente y abre la nueva; devuelve verdadero si el espacio ya lo ocupa otro nodo. */
    private boolean reassign(UUID nodeId, UUID target) {
        store.lock(nodeId);
        UUID current = store.find(nodeId).map(NodeStore.Row::spaceId).orElse(null);
        if (java.util.Objects.equals(current, target)) {
            return false;
        }
        if (target != null && store.spaceTakenByOther(target, nodeId)) {
            return true;
        }
        store.closeAssignment(nodeId);
        if (target != null) {
            store.assign(nodeId, target);
        }
        return false;
    }

    /** Cuerpo {@code Node}; {@code is_emulated} solo lo ve el administrador (rótulo «Nodo emulado»). */
    static Map<String, Object> view(NodeStore.Row n, Caller caller) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("node_id", n.nodeId());
        m.put("hardware_model", n.hardwareModel());
        m.put("has_camera", n.hasCamera());
        if (caller.admin()) {
            m.put("is_emulated", n.emulated());
        }
        m.put("status", n.status());
        m.put("space_id", n.spaceId());
        m.put("online", "online".equals(n.linkState()));
        m.put("agent_version", n.agentVersion() == null || n.agentVersion().isBlank() ? null : n.agentVersion());
        m.put("config_version", n.configVersion());
        m.put("config_sync", configSync(n));
        m.put("model_version", n.modelVersion());
        Instant seen = n.lastSeenAt();
        m.put("last_seen_at", seen == null ? null : seen.toString());
        m.put("display_name", n.displayName());
        m.put("queue_depth", n.queueDepth());
        m.put("quarantine_state", n.quarantineState());
        m.put("location", n.lat() == null || n.lon() == null ? null : Map.of("lat", n.lat(), "lon", n.lon()));
        m.put("mode", n.mode());
        m.put("mode_source", n.modeSource());
        m.put("fleet_group", n.fleetGroup());
        m.put("decommissioned_at", n.decommissionedAt() == null ? null : n.decommissionedAt().toString());
        m.put("cert_not_after", n.certNotAfter() == null ? null : n.certNotAfter().toString());
        return m;
    }

    /** Deseada contra reportada en la misma fila (IUI-F1-19); nulo si no se publicó configuración o el nodo aún no reportó. */
    private static String configSync(NodeStore.Row n) {
        if (n.desiredConfigVersion() == null || n.lastSeenAt() == null) {
            return null;
        }
        return n.configVersion() == n.desiredConfigVersion() ? "in_sync" : "pending";
    }
}
