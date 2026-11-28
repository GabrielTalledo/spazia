package pe.edu.pucp.tesis.spazia.devices.internal.instant;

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

    @Override
    public boolean isOperational(UUID nodeId) {
        boolean ready = jdbc.sql("""
                SELECT count(*) > 0 FROM node
                WHERE node_id = ? AND has_camera AND status <> 'retired' AND link_state = 'online'
                  AND vision_operational IS DISTINCT FROM false
                """).param(nodeId).query(Boolean.class).single();
        return ready && visionEnabled(nodeId);
    }

    private boolean visionEnabled(UUID nodeId) {
        return gateway.readConfigShadow(nodeId).map(json::readTree)
                .map(doc -> doc.path("state").path("desired").path("vision").path("enabled"))
                .filter(JsonNode::isBoolean).map(JsonNode::asBoolean).orElse(false);
    }
}
