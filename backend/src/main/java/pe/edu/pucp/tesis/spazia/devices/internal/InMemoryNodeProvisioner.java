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
public class InMemoryNodeProvisioner implements NodeProvisioner {

    private final java.util.List<String> detached = new java.util.concurrent.CopyOnWriteArrayList<>();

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
    public Rotated rotateIssue(UUID nodeId, String csrPem) {
        return describe(issue(nodeId, csrPem));
    }

    /** El certificado ficticio no es legible: su vigencia es de un año desde ahora. */
    @Override
    public Rotated describe(Issued issued) {
        java.time.Instant now = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        return new Rotated(issued.certificateId(), issued.certificatePem(), now, now.plus(java.time.Duration.ofDays(365)));
    }

    @Override
    public void detach(UUID nodeId, String certificateId) {
        detached.add(certificateId);
    }

    /** Certificados separados de su cosa (acción {@code detach}), en orden. */
    public java.util.List<String> detached() {
        return java.util.List.copyOf(detached);
    }

    @Override
    public void attachPolicy(UUID nodeId, String certificateId) {
        // En memoria no hay política que vincular; el paso queda registrado igual en node_onboarding.
    }
}
