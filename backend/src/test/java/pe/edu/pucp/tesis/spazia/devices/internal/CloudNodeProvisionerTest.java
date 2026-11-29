package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import tools.jackson.databind.json.JsonMapper;

/** FE-52, ADR-0014: el adaptador de la nube invoca a la función con la acción y los datos exactos y propaga cualquier falla. */
class CloudNodeProvisionerTest {

    private static final String CERT = "a".repeat(64);
    private final LambdaClient lambda = mock(LambdaClient.class);
    private final IotProperties props = new IotProperties("data.example", null, "prod", "us-east-1");
    private final CloudNodeProvisioner provisioner = new CloudNodeProvisioner(lambda, props, "");
    private final UUID node = UUID.randomUUID();

    private void respond(int status, String functionError, String body) {
        when(lambda.invoke(any(InvokeRequest.class))).thenReturn(InvokeResponse.builder().statusCode(status).functionError(functionError)
                .payload(SdkBytes.fromUtf8String(body)).build());
    }

    @Test
    @DisplayName("issue invoca a tesis-spazia-<entorno>-node-provisioner con la CSR y devuelve el certificado")
    void issueInvokesFunction() {
        respond(200, null, "{\"certificateId\":\"" + CERT + "\",\"certificatePem\":\"PEM\"}");
        var issued = provisioner.issue(node, "CSR");
        assertThat(issued).isEqualTo(new NodeProvisioner.Issued(CERT, "PEM"));
        var captor = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambda).invoke(captor.capture());
        assertThat(captor.getValue().functionName()).isEqualTo("tesis-spazia-prod-node-provisioner");
        assertThat(captor.getValue().payload().asUtf8String()).contains("\"action\":\"issue\"", "\"nodeId\":\"" + node + "\"", "\"csr\":\"CSR\"");
    }

    @Test
    @DisplayName("attachPolicy envía el certificado y exige la confirmación del vínculo")
    void attachPolicyRequiresConfirmation() {
        respond(200, null, "{\"attached\":true}");
        provisioner.attachPolicy(node, CERT);
        var captor = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambda).invoke(captor.capture());
        assertThat(captor.getValue().payload().asUtf8String()).contains("\"action\":\"attach_policy\"", "\"certificateId\":\"" + CERT + "\"");

        respond(200, null, "{}");
        assertThatThrownBy(() -> provisioner.attachPolicy(node, CERT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ADR-0028: rotate_issue lee la vigencia del certificado devuelto y detach exige la confirmación")
    void rotationActions() throws Exception {
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init((KeyStore) null);
        // Un certificado público cualquiera del almacén de la JVM: basta para comprobar la lectura de fechas, sin claves.
        X509Certificate sample = ((X509TrustManager) trust.getTrustManagers()[0]).getAcceptedIssuers()[0];
        String pem = "-----BEGIN CERTIFICATE-----\n" + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(sample.getEncoded())
                + "\n-----END CERTIFICATE-----\n";
        respond(200, null, JsonMapper.builder().build().writeValueAsString(Map.of("certificateId", CERT, "certificatePem", pem)));
        var rotated = provisioner.rotateIssue(node, "CSR");
        assertThat(rotated.certificateId()).isEqualTo(CERT);
        assertThat(rotated.notBefore()).isEqualTo(sample.getNotBefore().toInstant());
        assertThat(rotated.notAfter()).isEqualTo(sample.getNotAfter().toInstant());

        respond(200, null, "{\"detached\":true}");
        provisioner.detach(node, CERT);
        var captor = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambda, times(2)).invoke(captor.capture());
        assertThat(captor.getAllValues().get(0).payload().asUtf8String())
                .contains("\"action\":\"rotate_issue\"", "\"nodeId\":\"" + node + "\"", "\"csr\":\"CSR\"");
        assertThat(captor.getAllValues().get(1).payload().asUtf8String())
                .contains("\"action\":\"detach\"", "\"certificateId\":\"" + CERT + "\"");

        respond(200, null, "{}");
        assertThatThrownBy(() -> provisioner.detach(node, CERT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("un error de la función o una respuesta sin certificado hacen fallar el paso")
    void failuresPropagate() {
        respond(200, "Unhandled", "{\"errorMessage\":\"x\"}");
        assertThatThrownBy(() -> provisioner.issue(node, "CSR")).isInstanceOf(IllegalStateException.class);
        respond(200, null, "{}");
        assertThatThrownBy(() -> provisioner.issue(node, "CSR")).isInstanceOf(IllegalStateException.class);
    }
}
