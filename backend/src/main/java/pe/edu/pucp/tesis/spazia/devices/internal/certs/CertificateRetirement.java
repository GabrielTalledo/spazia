package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeProvisioner;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.NodeCertificateRevocation;
import pe.edu.pucp.tesis.spazia.devices.internal.models.JobsGateway;

/**
 * Retiro de un certificado (ADR-0028, RG-07): {@code UpdateCertificate} a {@code REVOKED}, separación de política y cosa y la marca en el
 * registro. La baja del nodo (SPEC-027 R1) los retira todos; la rotación, solo cuando la regla de INV-12 lo permite.
 */
@Component
class CertificateRetirement implements NodeCertificateRevocation {

    private static final Logger LOG = LoggerFactory.getLogger(CertificateRetirement.class);

    private final CertificateStore store;
    private final DeviceGateway gateway;
    private final NodeProvisioner provisioner;
    private final JobsGateway jobs;
    private final Clock clock;

    CertificateRetirement(CertificateStore store, DeviceGateway gateway, NodeProvisioner provisioner, JobsGateway jobs, Clock clock) {
        this.store = store;
        this.gateway = gateway;
        this.provisioner = provisioner;
        this.jobs = jobs;
        this.clock = clock;
    }

    /** Revoca y separa el certificado; si el proveedor falla, la excepción deshace la transacción y nada queda marcado. */
    void retire(UUID nodeId, String certificateId, String reason) {
        gateway.revokeCertificate(certificateId);
        provisioner.detach(nodeId, certificateId);
        store.markRevoked(certificateId, reason, clock.instant());
    }

    /** Revoca y separa, sin tocar el registro, un certificado cuya fila no llegó a confirmarse; el fallo solo se registra. */
    void discard(UUID nodeId, String certificateId) {
        try {
            gateway.revokeCertificate(certificateId);
            provisioner.detach(nodeId, certificateId);
        } catch (RuntimeException e) {
            LOG.error("Certificado emitido sin registrar y sin revocar: nodo {} certificado {}", nodeId, certificateId, e);
        }
    }

    @Override
    public int revokeForDecommission(UUID nodeId) {
        var usable = store.usable(nodeId);
        usable.forEach(id -> retire(nodeId, id, "decommissioned"));
        store.openRotation(nodeId).ifPresent(rotation -> {
            jobs.cancel(rotation.jobId());
            store.finish(rotation.rotationId(), "expired", null, clock.instant());
        });
        return usable.size();
    }
}
