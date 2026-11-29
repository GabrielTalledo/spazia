package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeProvisioner;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pasos 2 a 4 de la rotación (ADR-0028, INV-06, RG-07): recibe la CSR del nodo, comprueba que pertenece a una rotación abierta de ese
 * nodo, la manda firmar y devuelve el certificado público. La clave privada nunca sale del nodo.
 */
@Component
class CsrMessageHandler implements NodeMessageHandler {

    private static final Logger LOG = LoggerFactory.getLogger(CsrMessageHandler.class);

    private final CertificateStore store;
    private final RotationService rotations;
    private final CertificateRetirement retirement;
    private final NodeProvisioner provisioner;
    private final DeviceGateway gateway;
    private final JsonMapper mapper;
    private final java.time.Clock clock;

    CsrMessageHandler(CertificateStore store, RotationService rotations, CertificateRetirement retirement, NodeProvisioner provisioner,
                      DeviceGateway gateway, JsonMapper mapper, java.time.Clock clock) {
        this.store = store;
        this.rotations = rotations;
        this.retirement = retirement;
        this.provisioner = provisioner;
        this.gateway = gateway;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public String kind() {
        return "csr";
    }

    @Override
    public HandlerResult handle(NodeMessage message) {
        UUID rotationId = UUID.fromString(message.body().path("rotation_id").asString());
        Optional<CertificateStore.Rotation> found = store.lockRotation(rotationId, message.nodeId());
        if (found.isEmpty() || !found.get().open()) {
            LOG.warn("CSR sin rotación abierta: nodo {} rotación {}", message.nodeId(), rotationId);
            return HandlerResult.created(0);
        }
        CertificateStore.Rotation rotation = found.get();
        if (!"requested".equals(rotation.status())) {
            return HandlerResult.duplicate();
        }
        String csr = message.body().path("csr_pem").asString();
        if (!CsrValidator.valid(csr, message.nodeId())) {
            rotations.close(rotation, "failed", "csr_invalid", null);
            return HandlerResult.created(1);
        }
        issue(rotation, csr);
        return HandlerResult.created(1);
    }

    private void issue(CertificateStore.Rotation rotation, String csr) {
        NodeProvisioner.Rotated issued;
        try {
            issued = provisioner.rotateIssue(rotation.nodeId(), csr);
        } catch (RuntimeException e) {
            LOG.warn("El aprovisionador no firmó la CSR de la rotación {}", rotation.rotationId(), e);
            rotations.close(rotation, "failed", "issue_failed", null);
            return;
        }
        revokeOnRollback(rotation.nodeId(), issued.certificateId());
        store.insertPending(issued.certificateId(), rotation.nodeId(), issued.notBefore(), issued.notAfter(), clock.instant());
        store.issued(rotation.rotationId(), issued.certificateId());
        try {
            gateway.publishCertificateIssued(rotation.nodeId(), mapper.writeValueAsString(issuedMessage(rotation, issued)));
        } catch (RuntimeException e) {
            LOG.warn("No se pudo entregar el certificado de la rotación {}", rotation.rotationId(), e);
            rotations.close(rotation, "failed", "issue_failed", issued.certificateId());
        }
    }

    /** Si la transacción del mensaje se deshace, el certificado ya emitido queda sin registro: se revoca para que no sea utilizable. */
    private void revokeOnRollback(UUID nodeId, String certificateId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    retirement.discard(nodeId, certificateId);
                }
            }
        });
    }

    private static Map<String, Object> issuedMessage(CertificateStore.Rotation rotation, NodeProvisioner.Rotated issued) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("v", 1);
        out.put("rotation_id", rotation.rotationId().toString());
        out.put("certificate_id", issued.certificateId());
        out.put("certificate_pem", issued.certificatePem());
        out.put("not_after", issued.notAfter().truncatedTo(ChronoUnit.SECONDS).toString());
        return out;
    }
}
