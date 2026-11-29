package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link NodeProvisioner} de la nube (FE-52, RNF-12, ADR-0014): el rol del núcleo no crea ni vincula en IoT, así que invoca a la
 * función {@code tesis-spazia-<entorno>-node-provisioner}, que tiene su propia IAM acotada. Cualquier falla de la invocación o de la
 * función se propaga y el alta queda {@code failed} en su paso, sin entregar un certificado que no conecta.
 */
@Component
@ConditionalOnExpression("!'${spazia.iot.data-endpoint:}'.isBlank()")
class CloudNodeProvisioner implements NodeProvisioner {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final LambdaClient lambda;
    private final String function;

    CloudNodeProvisioner(LambdaClient lambda, IotProperties props, @Value("${spazia.iot.provisioner-function:}") String function) {
        this.lambda = lambda;
        this.function = function == null || function.isBlank() ? "tesis-spazia-" + props.environment() + "-node-provisioner" : function;
    }

    @Override
    public Issued issue(UUID nodeId, String csrPem) {
        JsonNode out = invoke(Map.of("action", "issue", "nodeId", nodeId.toString(), "csr", csrPem));
        String id = out.path("certificateId").asString("");
        String pem = out.path("certificatePem").asString("");
        if (id.isBlank() || pem.isBlank()) {
            throw new IllegalStateException("El aprovisionador no devolvió el certificado.");
        }
        return new Issued(id, pem);
    }

    @Override
    public void attachPolicy(UUID nodeId, String certificateId) {
        JsonNode out = invoke(Map.of("action", "attach_policy", "nodeId", nodeId.toString(), "certificateId", certificateId));
        if (!out.path("attached").asBoolean(false)) {
            throw new IllegalStateException("El aprovisionador no confirmó el vínculo de la política.");
        }
    }

    @Override
    public Rotated rotateIssue(UUID nodeId, String csrPem) {
        JsonNode out = invoke(Map.of("action", "rotate_issue", "nodeId", nodeId.toString(), "csr", csrPem));
        String id = out.path("certificateId").asString("");
        String pem = out.path("certificatePem").asString("");
        if (id.isBlank() || pem.isBlank()) {
            throw new IllegalStateException("El aprovisionador no devolvió el certificado de la rotación.");
        }
        return CertificateValidity.of(id, pem);
    }

    @Override
    public void detach(UUID nodeId, String certificateId) {
        JsonNode out = invoke(Map.of("action", "detach", "nodeId", nodeId.toString(), "certificateId", certificateId));
        if (!out.path("detached").asBoolean(false)) {
            throw new IllegalStateException("El aprovisionador no confirmó la separación del certificado.");
        }
    }

    private JsonNode invoke(Map<String, String> payload) {
        InvokeResponse response = lambda.invoke(InvokeRequest.builder().functionName(function)
                .payload(SdkBytes.fromUtf8String(JSON.writeValueAsString(payload))).build());
        if (response.functionError() != null || response.statusCode() != 200) {
            throw new IllegalStateException("El aprovisionador de nodos falló: " + response.functionError());
        }
        return JSON.readTree(response.payload().asUtf8String());
    }
}
