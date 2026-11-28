package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.CountingStatus;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Conteo operativo de un nodo (SPEC-024 R5): en línea, con cámara, no retirado, con {@code vision.enabled = true} en la configuración
 * deseada del Shadow y sin {@code vision_operational = false} informado por el agente, que lo calcula con la calidad y la antigüedad
 * de su última muestra. Un agente que aún no informa el campo no se bloquea por él.
 */
@Component
class VisionStatus implements CountingStatus {

    private final JdbcClient jdbc;
    private final DeviceGateway gateway;
    private final JsonMapper json;

    VisionStatus(JdbcClient jdbc, DeviceGateway gateway, JsonMapper json) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.json = json;
    }

    /** El valor que reporta el agente se guarda como caché en {@code node} antes de decidir. */
    @Override
    public boolean isOperational(UUID nodeId) {
        Optional<JsonNode> state = gateway.readConfigShadow(nodeId).map(json::readTree).map(doc -> doc.path("state"));
        state.map(s -> s.path("reported").path("vision_operational")).filter(JsonNode::isBoolean)
                .ifPresent(reported -> remember(nodeId, reported.asBoolean()));
        boolean enabled = state.map(s -> s.path("desired").path("vision").path("enabled")).filter(JsonNode::isBoolean)
                .map(JsonNode::asBoolean).orElse(false);
        return enabled && jdbc.sql("""
                SELECT count(*) > 0 FROM node
                WHERE node_id = ? AND has_camera AND status <> 'retired' AND link_state = 'online'
                  AND vision_operational IS DISTINCT FROM false
                """).param(nodeId).query(Boolean.class).single();
    }

    private void remember(UUID nodeId, boolean operational) {
        jdbc.sql("UPDATE node SET vision_operational = :value WHERE node_id = :node AND vision_operational IS DISTINCT FROM :value")
                .param("value", operational).param("node", nodeId).update();
    }
}
