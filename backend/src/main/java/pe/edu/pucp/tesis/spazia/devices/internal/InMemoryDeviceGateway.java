package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.ShadowVersionConflictException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Doble en memoria de {@link DeviceGateway} para pruebas y para el perfil local (sin {@code SPAZIA_IOT_DATA_ENDPOINT}): registra las
 * llamadas y mantiene el Shadow {@code config} con la mezcla de {@code desired} que haría IoT Core.
 */
@Component
@ConditionalOnExpression("'${spazia.iot.data-endpoint:}'.isBlank()")
public class InMemoryDeviceGateway implements DeviceGateway {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<UUID> deactivated = new CopyOnWriteArrayList<>();
    private final List<UUID> activated = new CopyOnWriteArrayList<>();
    private final List<String> published = new CopyOnWriteArrayList<>();
    private final List<UUID> shadowWrites = new CopyOnWriteArrayList<>();
    private final Map<UUID, ObjectNode> shadows = new ConcurrentHashMap<>();
    private final List<String> revoked = new CopyOnWriteArrayList<>();
    private final List<String> issued = new CopyOnWriteArrayList<>();

    @Override
    public void deactivateCertificate(UUID nodeId) {
        deactivated.add(nodeId);
    }

    @Override
    public void activateCertificate(UUID nodeId) {
        activated.add(nodeId);
    }

    @Override
    public Optional<String> readConfigShadow(UUID nodeId) {
        return Optional.ofNullable(shadows.get(nodeId)).map(JsonNode::toString);
    }

    @Override
    public void writeConfigShadow(UUID nodeId, String document) {
        apply(nodeId, document, null);
    }

    @Override
    public void writeConfigShadow(UUID nodeId, String document, long expectedShadowVersion) {
        apply(nodeId, document, expectedShadowVersion);
    }

    /** Mezcla {@code desired} y sube la versión del Shadow de forma atómica, como IoT Core; con versión esperada distinta, conflicto. */
    private void apply(UUID nodeId, String document, Long expected) {
        JsonNode desired = JSON.readTree(document).path("state").path("desired");
        shadows.compute(nodeId, (id, current) -> {
            ObjectNode doc = current == null ? JSON.createObjectNode() : current;
            if (expected != null && doc.path("version").asLong(0) != expected) {
                throw new ShadowVersionConflictException("versión del Shadow distinta de " + expected);
            }
            doc.withObject("/state").set("desired", desired);
            doc.put("version", doc.path("version").asLong(0) + 1);
            return doc;
        });
        shadowWrites.add(nodeId);
    }

    @Override
    public void publishCommand(UUID nodeId, String message) {
        published.add(nodeId + "|" + message);
    }

    @Override
    public void revokeCertificate(String certificateId) {
        revoked.add(certificateId);
    }

    @Override
    public void publishCertificateIssued(UUID nodeId, String message) {
        issued.add(nodeId + "|" + message);
    }

    /** Certificados revocados ({@code UpdateCertificate(REVOKED)}), en orden de llamada. */
    public List<String> revoked() {
        return List.copyOf(revoked);
    }

    /** Mensajes {@code cert-issued.v1} publicados como {@code node_id|mensaje}, en orden. */
    public List<String> issued() {
        return List.copyOf(issued);
    }

    /** Simula el informe del nodo en {@code state.reported} (lo que hace el agente al aplicar la configuración). */
    public void report(UUID nodeId, String reportedJson) {
        shadows.compute(nodeId, (id, current) -> {
            ObjectNode doc = current == null ? JSON.createObjectNode() : current;
            doc.withObject("/state").set("reported", JSON.readTree(reportedJson));
            doc.put("version", doc.path("version").asLong(0) + 1);
            return doc;
        });
    }

    /** Nodos con certificado desactivado, en orden de llamada. */
    public List<UUID> deactivated() {
        return List.copyOf(deactivated);
    }

    /** Nodos con certificado reactivado, en orden de llamada. */
    public List<UUID> activated() {
        return List.copyOf(activated);
    }

    /** Órdenes publicadas como {@code node_id|mensaje}, en orden. */
    public List<String> published() {
        return List.copyOf(published);
    }

    /** Escrituras del Shadow {@code config}, en orden. */
    public List<UUID> shadowWrites() {
        return List.copyOf(shadowWrites);
    }
}
