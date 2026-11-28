package pe.edu.pucp.tesis.spazia.devices.internal.zones;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.space.ZoneCatalog;
import pe.edu.pucp.tesis.spazia.space.ZoneSetPublished;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Lleva una versión de zonas publicada a sus nodos (ADR-0024 P1): primero el Shadow {@code zones} y después
 * {@code vision.zones_version} en el Shadow {@code config}, para que el nodo nunca vea una versión sin sus polígonos. Repetir el evento
 * no cambia nada y una versión anterior no pisa a una posterior.
 */
@Component
class ZoneShadowPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(ZoneShadowPublisher.class);

    private final ZoneCatalog catalog;
    private final ZonesShadow zones;
    private final DeviceGateway gateway;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    ZoneShadowPublisher(ZoneCatalog catalog, ZonesShadow zones, DeviceGateway gateway, JdbcClient jdbc, JsonMapper json) {
        this.catalog = catalog;
        this.zones = zones;
        this.gateway = gateway;
        this.jdbc = jdbc;
        this.json = json;
    }

    @ApplicationModuleListener
    void on(ZoneSetPublished event) {
        String document = document(event);
        for (UUID nodeId : targets(event)) {
            int current = zones.read(nodeId).map(json::readTree)
                    .map(doc -> doc.path("state").path("desired").path("zones_version").asInt(0)).orElse(0);
            if (current > event.version()) {
                continue;
            }
            zones.write(nodeId, document);
            announce(nodeId, event.version());
        }
    }

    private List<UUID> targets(ZoneSetPublished event) {
        if (event.nodeId() != null) {
            return List.of(event.nodeId());
        }
        return jdbc.sql("""
                SELECT n.node_id FROM node_assignment a
                JOIN node n ON n.node_id = a.node_id
                WHERE a.space_id = ? AND a.valid @> now() AND n.has_camera AND n.status <> 'retired'
                """).param(event.spaceId()).query(UUID.class).list();
    }

    private String document(ZoneSetPublished event) {
        ObjectNode desired = json.createObjectNode().put("schema", "zone-set/1").put("zones_version", event.version())
                .put("image_width_px", event.imageWidthPx());
        ArrayNode list = desired.putArray("zones");
        for (ZoneCatalog.ZoneView zone : active(event)) {
            ObjectNode item = list.addObject().put("zone_id", zone.zoneId().toString()).put("name", zone.name());
            ArrayNode points = item.putArray("polygon_px");
            zone.polygonPx().forEach(point -> points.add(point[0]).add(point[1]));
        }
        ObjectNode root = json.createObjectNode();
        root.putObject("state").set("desired", desired);
        return root.toString();
    }

    private List<ZoneCatalog.ZoneView> active(ZoneSetPublished event) {
        return catalog.zones(event.spaceId(), event.version()).stream().filter(ZoneCatalog.ZoneView::active).toList();
    }

    /** Un nodo sin el bloque de conteo completo conserva su configuración; un conflicto de versión deja el evento para reintento. */
    private void announce(UUID nodeId, int version) {
        JsonNode doc = gateway.readConfigShadow(nodeId).map(json::readTree).orElse(null);
        JsonNode desired = doc == null ? null : doc.path("state").path("desired");
        JsonNode vision = desired == null ? null : desired.path("vision");
        if (vision == null || !vision.has("enabled") || !vision.has("every_s") || !vision.has("model")) {
            LOG.warn("Zonas enviadas sin anunciar la versión: el nodo {} no tiene configurado el conteo", nodeId);
            return;
        }
        if (vision.path("zones_version").asInt(0) >= version) {
            return;
        }
        ObjectNode next = (ObjectNode) desired.deepCopy();
        next.withObject("/vision").put("zones_version", version);
        int configVersion = desired.path("version").asInt(0) + 1;
        next.put("version", configVersion);
        ObjectNode root = json.createObjectNode();
        root.putObject("state").set("desired", next);
        gateway.writeConfigShadow(nodeId, root.toString(), doc.path("version").asLong(0));
        jdbc.sql("UPDATE node SET desired_config_version = ? WHERE node_id = ?").param(configVersion).param(nodeId).update();
    }
}
