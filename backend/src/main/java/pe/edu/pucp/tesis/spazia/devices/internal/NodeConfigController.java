package pe.edu.pucp.tesis.spazia.devices.internal;

import pe.edu.pucp.tesis.spazia.devices.internal.instant.AgentParamsGate;
import com.networknt.schema.Error;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.ShadowVersionConflictException;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Configuración del nodo por el Shadow {@code config} (R24, R4, CP-15, D-07): {@code getNodeConfig}, {@code setNodeConfig} y
 * {@code setSpaceNodeConfig}. Valida contra {@code node-config/2} y el límite de 8 KB antes de llamar al Shadow; la versión debe ser la
 * vigente + 1. No hay copia local: el Shadow es la fuente y la lectura devuelve lo deseado, lo reportado y si ya coinciden.
 */
@RestController
class NodeConfigController {

    /** Límite del documento del Shadow en bytes (D-07 L862). */
    static final int SHADOW_LIMIT = 8192;

    /** Configuración de fábrica (node-config/2, versión 1): lectura cada 10 s, publicación cada 60 s y horario 07:00 a 22:00 (Lima). */
    private static final String DEFAULT_CONFIG = """
            {"schema":"node-config/2","version":1,
             "sampling":{"read_every_s":10},
             "publishing":{"every_s":60,"idle_every_s":300,"on_change":true,"heartbeat_every_s":300},
             "schedule":{"active":"07:00-22:00","tz":"America/Lima"},
             "alarms":{"local_display":true,"local_sound":true},
             "display":{"page_every_s":8}}
            """;

    private final DeviceGateway gateway;
    private final NodeSchemaValidator validator;
    private final NodeStore store;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final JsonMapper json;
    private final AgentParamsGate agentParams;

    NodeConfigController(DeviceGateway gateway, NodeSchemaValidator validator, NodeStore store, NodeAccess access,
                         ProblemFactory problems, JsonMapper json, AgentParamsGate agentParams) {
        this.gateway = gateway;
        this.validator = validator;
        this.store = store;
        this.access = access;
        this.problems = problems;
        this.json = json;
        this.agentParams = agentParams;
    }

    @GetMapping("/api/v1/nodes/{node_id}/config")
    ResponseEntity<?> get(@PathVariable("node_id") UUID nodeId, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (store.find(nodeId).filter(n -> access.visible(caller, n)).isEmpty()) {
            return problems.response(request, 404, null);
        }
        Optional<JsonNode> state = shadowState(nodeId);
        if (state.isEmpty() || !state.get().path("desired").isObject()) {
            // Nodo que aún no recibió configuración (recién dado de alta): se materializa la de fábrica en el Shadow, versión 1,
            // para que la consola la muestre y el siguiente PUT (versión 2) sea coherente. Antes respondía 404 (defecto QA F2).
            state = materializeDefault(nodeId);
        }
        return ResponseEntity.ok(view(state.get(), store.find(nodeId).map(NodeStore.Row::configVersion).orElse(-1)));
    }

    private Optional<JsonNode> materializeDefault(UUID nodeId) {
        Optional<JsonNode> doc = gateway.readConfigShadow(nodeId).map(json::readTree);
        long shadowVersion = doc.map(d -> d.path("version").asLong(0)).orElse(0L);
        JsonNode defaults = json.readTree(DEFAULT_CONFIG);
        try {
            gateway.writeConfigShadow(nodeId, "{\"state\":{\"desired\":" + defaults + "}}", shadowVersion);
            store.setDesiredConfigVersion(nodeId, 1);
        } catch (ShadowVersionConflictException e) {
            // Otra escritura se adelantó: se lee lo que quedó.
        }
        return shadowState(nodeId).filter(st -> st.path("desired").isObject())
                .or(() -> Optional.of(json.createObjectNode().set("desired", defaults)));
    }

    @PutMapping("/api/v1/nodes/{node_id}/config")
    ResponseEntity<?> set(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (store.find(nodeId).isEmpty()) {
            return problems.response(request, 404, null);
        }
        return write(nodeId, body, request);
    }

    @PutMapping("/api/v1/spaces/{space_id}/nodes/{node_id}/config")
    ResponseEntity<?> setInSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("node_id") UUID nodeId,
                                 @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), NodeAccess.STAFF, request);
        if (denied.isEmpty()) {
            denied = access.checkSpace(spaceId, NodeAccess.STAFF, request);
        }
        if (denied.isPresent()) {
            return denied.get();
        }
        // Ruta espejo: el nodo debe estar asignado hoy a ese espacio; si no, 404 (DLT-036).
        if (store.find(nodeId).filter(n -> spaceId.equals(n.spaceId())).isEmpty()) {
            return problems.response(request, 404, null);
        }
        return write(nodeId, body, request);
    }

    private ResponseEntity<?> write(UUID nodeId, JsonNode body, HttpServletRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        for (Error e : validator.validate("node-config", body)) {
            String path = e.getInstanceLocation().toString().replaceFirst("^/", "").replace('/', '.');
            issues.add(new FieldIssue(path.isEmpty() ? "body" : path, "El valor no cumple el formato de configuración (node-config/2)."));
        }
        String document = issues.isEmpty() ? "{\"state\":{\"desired\":" + body + "}}" : null;
        if (document != null && document.getBytes(StandardCharsets.UTF_8).length > SHADOW_LIMIT) {
            issues.add(new FieldIssue("body", "La configuración supera el límite de 8 KB del Shadow."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 422, issues);
        }
        Optional<JsonNode> doc = gateway.readConfigShadow(nodeId).map(json::readTree);
        Optional<JsonNode> current = doc.map(d -> d.path("state"));
        int vigente = current.map(s -> s.path("desired").path("version").asInt(0)).orElse(0);
        if (body.get("version").asInt() != vigente + 1) {
            return problems.response(request, 409, null);
        }
        JsonNode reported = current.map(s -> s.path("reported")).filter(JsonNode::isObject).orElse(null);
        Optional<ResponseEntity<?>> rejected = checkAgentParams(nodeId, reported, body, request);
        if (rejected.isPresent()) {
            return rejected.get();
        }
        long shadowVersion = doc.map(d -> d.path("version").asLong(0)).orElse(0L);
        try {
            gateway.writeConfigShadow(nodeId, document, shadowVersion);
        } catch (ShadowVersionConflictException e) {
            // Otra publicación se adelantó entre la lectura y la escritura (AUD-F1-15).
            return problems.response(request, 409, null);
        }
        store.setConfigVersion(nodeId, vigente);
        store.setDesiredConfigVersion(nodeId, body.get("version").asInt());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("desired", body);
        view.put("reported", reported);
        view.put("in_sync", false);
        return ResponseEntity.accepted().body(view);
    }

    /** Los límites del agente que corre en el nodo se exigen además del contrato; sin ellos no se publica nada. */
    private Optional<ResponseEntity<?>> checkAgentParams(UUID nodeId, JsonNode reported, JsonNode body, HttpServletRequest request) {
        AgentParamsGate.Result result = agentParams.check(nodeId, reported, body.get("vision"));
        if (result.unresolved()) {
            return Optional.of(problems.response(request, 409, "agent_params_schema_unavailable", null));
        }
        if (result.violations().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(problems.response(request, 422,
                result.violations().stream().map(v -> new FieldIssue(v.pointer(), v.message())).toList()));
    }

    private Optional<JsonNode> shadowState(UUID nodeId) {
        return gateway.readConfigShadow(nodeId).map(doc -> json.readTree(doc).path("state"));
    }

    /** Vista {@code NodeConfigView}: coinciden cuando el nodo reportó (Shadow o latido) la versión deseada y el Shadow no trae diferencia. */
    private static Map<String, Object> view(JsonNode state, int heartbeatVersion) {
        JsonNode desired = state.path("desired");
        JsonNode reported = state.path("reported");
        int wanted = desired.path("version").asInt(-2);
        // R24: el nodo confirma la versión en el Shadow (config_version) o con el config_version de su último latido.
        boolean reportedOk = (reported.isObject() && reported.path("config_version").asInt(-1) == wanted) || heartbeatVersion == wanted;
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("desired", desired);
        view.put("reported", reported.isObject() ? reported : null);
        // El delta del Shadow incluye campos propios del documento (p. ej. version), así que no decide la sincronía.
        view.put("in_sync", reportedOk);
        return view;
    }
}
