package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetEndpoint;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.NodeDecommissionService;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/** {@code decommissionNode} (FE-53, SPEC-027 R1): solo {@code admin} con TOTP reciente y motivo; devuelve el nodo ya retirado. */
@RestController
class NodeDecommissionController extends FleetEndpoint {

    private static final int MAX_REASON = 300;

    private final NodeDecommissionService service;
    private final NodeStore store;
    private final NodeAccess access;

    NodeDecommissionController(NodeDecommissionService service, NodeStore store, NodeAccess access) {
        this.service = service;
        this.store = store;
        this.access = access;
    }

    @PostMapping("/api/v1/nodes/{node_id}/decommission")
    Map<String, Object> decommission(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = require(ADMIN);
        requireTotp(request);
        limitWrites(actor);
        String reason = body.path("reason").isString() ? body.get("reason").asString().trim() : "";
        if (reason.isEmpty() || reason.length() > MAX_REASON || body.size() != 1) {
            throw FleetError.invalid("reason", "Indica el motivo de la baja, de hasta " + MAX_REASON + " caracteres.");
        }
        service.decommission(nodeId, reason, actor.userId());
        return NodeController.view(store.find(nodeId).orElseThrow(), access.caller());
    }
}
