package pe.edu.pucp.tesis.spazia.devices.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * Doble de {@link NodeProvisioner} para pruebas y el perfil local (sin punto de IoT, como {@link InMemoryDeviceGateway}): deriva el
 * identificador del certificado de la CSR (SHA-256). Nunca rige en la nube, donde un certificado ficticio dejaría al nodo sin conexión.
 */
@Component
@ConditionalOnExpression("'${spazia.iot.data-endpoint:}'.isBlank()")
class InMemoryNodeProvisioner implements NodeProvisioner {

    @Override
    public Issued issue(UUID nodeId, String csrPem) {
        try {
            String id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(csrPem.getBytes(StandardCharsets.UTF_8)));
            return new Issued(id, "-----BEGIN CERTIFICATE-----\nlocal-" + nodeId + "\n-----END CERTIFICATE-----\n");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void attachPolicy(UUID nodeId, String certificateId) {
        // En memoria no hay política que vincular; el paso queda registrado igual en node_onboarding.
    }
}
