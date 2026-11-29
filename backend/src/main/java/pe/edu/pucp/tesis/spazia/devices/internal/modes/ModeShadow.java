package pe.edu.pucp.tesis.spazia.devices.internal.modes;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.ShadowVersionConflictException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Modo en el Shadow {@code config} (SPEC-027 R14 y R15, {@code node-config/2}): escribe {@code mode} y {@code mode_profile} en el
 * deseado con versión de configuración nueva y lee si el nodo ya lo informó en el reportado ({@code NodeModeState.applied}).
 */
@Component
class ModeShadow {

    private static final int ATTEMPTS = 3;

    private final DeviceGateway gateway;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    ModeShadow(DeviceGateway gateway, JdbcClient jdbc, JsonMapper json) {
        this.gateway = gateway;
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Escritura parcial del deseado (el Shadow la mezcla); un conflicto de versión del Shadow se reintenta con lo vigente. */
    void publish(UUID nodeId, String mode, ModeProfiles.Profile profile) {
        for (int attempt = 1; ; attempt++) {
            Optional<JsonNode> doc = gateway.readConfigShadow(nodeId).map(json::readTree);
            JsonNode desired = doc.map(d -> d.path("state").path("desired")).orElse(json.missingNode());
            int version = desired.path("version").asInt(0) + 1;
            ObjectNode next = json.createObjectNode();
            if (!desired.isObject() || !desired.has("schema")) {
                next.put("schema", "node-config/2");
            }
            next.put("version", version);
            next.put("mode", mode);
            ObjectNode block = next.putObject("mode_profile").put("version", profile.version())
                    .put("reading_interval_s", profile.readingIntervalS()).put("heartbeat_interval_s", profile.heartbeatIntervalS());
            // Nulo = visión en pausa; el Shadow borra la clave y el nodo la recibe ausente (node-config/2).
            if (profile.captureIntervalS() == null) {
                block.putNull("capture_interval_s");
            } else {
                block.put("capture_interval_s", profile.captureIntervalS());
            }
            block.put("display_template", profile.displayTemplate());
            ObjectNode root = json.createObjectNode();
            root.putObject("state").set("desired", next);
            try {
                gateway.writeConfigShadow(nodeId, root.toString(), doc.map(d -> d.path("version").asLong(0)).orElse(0L));
                jdbc.sql("UPDATE node SET desired_config_version = ? WHERE node_id = ?").params(version, nodeId).update();
                return;
            } catch (ShadowVersionConflictException e) {
                if (attempt >= ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    /** Si el reportado del Shadow ya dice el modo pedido. */
    boolean applied(UUID nodeId, String mode) {
        return gateway.readConfigShadow(nodeId).map(json::readTree)
                .map(d -> mode.equals(d.path("state").path("reported").path("mode").asString(null))).orElse(false);
    }
}
