package pe.edu.pucp.tesis.spazia.devices.internal.modes;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetEndpoint;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/**
 * {@code setNodeMode}, {@code setSpaceMode}, {@code listNodeModeProfiles} y {@code updateNodeModeProfile} (FE-59, SPEC-027 §2.1,
 * DLT-037): el {@code operator} cambia modos solo en sus espacios; los perfiles los edita solo el {@code admin}.
 */
@RestController
class ModeController extends FleetEndpoint {

    private final ModeService modes;
    private final ModeProfiles profiles;
    private final ModeShadow shadow;

    ModeController(ModeService modes, ModeProfiles profiles, ModeShadow shadow) {
        this.modes = modes;
        this.profiles = profiles;
        this.shadow = shadow;
    }

    @PutMapping("/api/v1/nodes/{node_id}/mode")
    Map<String, Object> setNodeMode(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body) {
        Actor actor = require(STAFF);
        ModeService.Target node = modes.target(nodeId).orElseThrow(FleetError::notFound);
        if (node.spaceId() == null) {
            // Un nodo sin espacio solo lo ve el admin (DLT-037).
            if (!"admin".equals(actor.role())) {
                throw FleetError.notFound();
            }
        } else {
            requireSpace(node.spaceId());
        }
        limitWrites(actor);
        return state(modes.setNodeMode(node, mode(body), reason(body), actor.userId()));
    }

    @PutMapping("/api/v1/spaces/{space_id}/mode")
    Map<String, Object> setSpaceMode(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        Actor actor = require(STAFF);
        requireSpace(spaceId);
        limitWrites(actor);
        ModeService.SpaceResult result = modes.setSpaceMode(spaceId, mode(body), reason(body), actor.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("space_id", result.spaceId());
        out.put("mode", result.mode());
        out.put("nodes", result.nodes().stream().map(this::state).toList());
        out.put("skipped", result.skipped().stream()
                .map(s -> Map.<String, Object>of("node_id", s.nodeId(), "reason", s.reason())).toList());
        return out;
    }

    @GetMapping("/api/v1/node-mode-profiles")
    List<Map<String, Object>> listProfiles() {
        require(STAFF);
        return profiles.list().stream().map(ModeProfiles.Profile::view).toList();
    }

    @PutMapping("/api/v1/node-mode-profiles/{mode}")
    Map<String, Object> updateProfile(@PathVariable("mode") String mode, @RequestBody JsonNode body) {
        Actor actor = require(ADMIN);
        limitWrites(actor);
        return profiles.update(mode, body, actor.userId()).view();
    }

    private Map<String, Object> state(ModeService.Target t) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("node_id", t.nodeId());
        out.put("mode", t.mode());
        out.put("mode_source", t.modeSource());
        out.put("applied", shadow.applied(t.nodeId(), t.mode()));
        out.put("changed_at", t.changedAt());
        return out;
    }

    private static String mode(JsonNode body) {
        String mode = body.path("mode").asString("");
        if (!ModeProfiles.MODES.contains(mode)) {
            throw FleetError.invalid("mode", "Elige un modo: normal, evento o mantenimiento.");
        }
        return mode;
    }

    private static String reason(JsonNode body) {
        JsonNode reason = body.path("reason");
        if (reason.isMissingNode() || reason.isNull()) {
            return null;
        }
        if (!reason.isString() || reason.asString().length() > 200) {
            throw FleetError.invalid("reason", "El motivo admite hasta 200 caracteres.");
        }
        return reason.asString();
    }
}
