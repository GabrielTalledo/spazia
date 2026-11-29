package pe.edu.pucp.tesis.spazia.devices.internal;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.ShadowVersionConflictException;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.iot.IotClient;
import software.amazon.awssdk.services.iot.model.CertificateStatus;
import software.amazon.awssdk.services.iot.model.ListThingPrincipalsRequest;
import software.amazon.awssdk.services.iot.model.ListThingPrincipalsResponse;
import software.amazon.awssdk.services.iot.model.UpdateCertificateRequest;
import software.amazon.awssdk.services.iotdataplane.IotDataPlaneClient;
import software.amazon.awssdk.services.iotdataplane.model.ConflictException;
import software.amazon.awssdk.services.iotdataplane.model.GetThingShadowRequest;
import software.amazon.awssdk.services.iotdataplane.model.PublishRequest;
import software.amazon.awssdk.services.iotdataplane.model.ResourceNotFoundException;
import software.amazon.awssdk.services.iotdataplane.model.UpdateThingShadowRequest;

/**
 * Adaptador de AWS IoT de {@link DeviceGateway} (D-07 L901, RNF-12, decisión 1 del lote): Shadow con nombre {@code config}, órdenes en
 * {@code tesis-spazia/<entorno>/v1/<node_id>/commands} con QoS 1 y estado del certificado. Solo usa las operaciones que el rol del
 * núcleo tiene permitidas: nunca crea things, políticas ni certificados ni los borra.
 */
class AwsDeviceGateway implements DeviceGateway {

    static final String SHADOW_NAME = "config";
    private static final String CERT_MARK = ":cert/";

    private final IotDataPlaneClient data;
    private final IotClient control;
    private final String environment;

    AwsDeviceGateway(IotDataPlaneClient data, IotClient control, String environment) {
        this.data = data;
        this.control = control;
        this.environment = environment;
    }

    @Override
    public void deactivateCertificate(UUID nodeId) {
        setCertificates(nodeId, CertificateStatus.INACTIVE);
    }

    @Override
    public void activateCertificate(UUID nodeId) {
        setCertificates(nodeId, CertificateStatus.ACTIVE);
    }

    @Override
    public Optional<String> readConfigShadow(UUID nodeId) {
        try {
            var response = data.getThingShadow(
                    GetThingShadowRequest.builder().thingName(nodeId.toString()).shadowName(SHADOW_NAME).build());
            return Optional.of(response.payload().asString(StandardCharsets.UTF_8));
        } catch (ResourceNotFoundException e) {
            return Optional.empty();
        }
    }

    @Override
    public void writeConfigShadow(UUID nodeId, String document) {
        data.updateThingShadow(UpdateThingShadowRequest.builder().thingName(nodeId.toString()).shadowName(SHADOW_NAME)
                .payload(SdkBytes.fromString(document, StandardCharsets.UTF_8)).build());
    }

    @Override
    public void writeConfigShadow(UUID nodeId, String document, long expectedShadowVersion) {
        // El campo version del documento hace que IoT Core responda 409 si la versión vigente del Shadow es otra.
        String versioned = document.substring(0, document.length() - 1) + ",\"version\":" + expectedShadowVersion + "}";
        try {
            writeConfigShadow(nodeId, versioned);
        } catch (ConflictException e) {
            throw new ShadowVersionConflictException("El Shadow del nodo " + nodeId + " ya no está en la versión " + expectedShadowVersion);
        }
    }

    @Override
    public void publishCommand(UUID nodeId, String message) {
        data.publish(PublishRequest.builder().topic(commandsTopic(nodeId)).qos(1)
                .payload(SdkBytes.fromString(message, StandardCharsets.UTF_8)).build());
    }

    @Override
    public void revokeCertificate(String certificateId) {
        control.updateCertificate(UpdateCertificateRequest.builder().certificateId(certificateId).newStatus(CertificateStatus.REVOKED).build());
    }

    @Override
    public void publishCertificateIssued(UUID nodeId, String message) {
        data.publish(PublishRequest.builder().topic("tesis-spazia/" + environment + "/v1/" + nodeId + "/cert/issued").qos(1)
                .payload(SdkBytes.fromString(message, StandardCharsets.UTF_8)).build());
    }

    /** Tópico de órdenes del nodo (SPEC-007): el segmento {@code <node_id>} es también el nombre del thing (INV-06). */
    String commandsTopic(UUID nodeId) {
        return "tesis-spazia/" + environment + "/v1/" + nodeId + "/commands";
    }

    private void setCertificates(UUID nodeId, CertificateStatus status) {
        List<String> certificates = certificateIds(nodeId);
        if (certificates.isEmpty()) {
            throw new IllegalStateException("El nodo " + nodeId + " no tiene un certificado adjunto");
        }
        for (String id : certificates) {
            control.updateCertificate(UpdateCertificateRequest.builder().certificateId(id).newStatus(status).build());
        }
    }

    private List<String> certificateIds(UUID nodeId) {
        List<String> ids = new ArrayList<>();
        String token = null;
        do {
            ListThingPrincipalsResponse page = control.listThingPrincipals(
                    ListThingPrincipalsRequest.builder().thingName(nodeId.toString()).nextToken(token).build());
            for (String principal : page.principals()) {
                int at = principal.indexOf(CERT_MARK);
                if (at >= 0) {
                    ids.add(principal.substring(at + CERT_MARK.length()));
                }
            }
            token = page.nextToken();
        } while (token != null);
        return ids;
    }
}
