package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.CertificateRotated;
import pe.edu.pucp.tesis.spazia.devices.CertificateRotationFailed;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import pe.edu.pucp.tesis.spazia.devices.internal.models.JobsGateway;
import tools.jackson.databind.json.JsonMapper;

/**
 * Inicio y cierre de una rotación (FE-54, SPEC-027 R5 a R7, ADR-0028, INV-12): crea el trabajo del nodo, revoca el certificado anterior
 * solo cuando el nodo confirma que conectó con el nuevo y, ante cualquier falla, revoca el nuevo y deja el anterior intacto.
 */
@Component
class RotationService {

    private static final Logger LOG = LoggerFactory.getLogger(RotationService.class);

    private final CertificateStore store;
    private final CertificateRetirement retirement;
    private final JobsGateway jobs;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;
    private final JsonMapper mapper;
    private final Clock clock;

    RotationService(CertificateStore store, CertificateRetirement retirement, JobsGateway jobs, JdbcClient jdbc,
                    TransactionTemplate transaction, AuditTrail audit, ApplicationEventPublisher events, MeterRegistry meters,
                    JsonMapper mapper, Clock clock) {
        this.store = store;
        this.retirement = retirement;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.audit = audit;
        this.events = events;
        this.meters = meters;
        this.mapper = mapper;
        this.clock = clock;
    }

    private record NodeState(String status, String linkState) {
    }

    /**
     * Abre una rotación y crea su trabajo. {@code actor} nulo = tarea programada, que la crea aunque el nodo esté desconectado (el
     * trabajo espera en la cola hasta su plazo); a mano exige el nodo en línea.
     */
    CertificateStore.Rotation request(UUID nodeId, UUID actor) {
        UUID rotationId = UUID.randomUUID();
        String jobId = "tesis-spazia-rot-" + rotationId;
        String trigger = actor == null ? "scheduled" : "manual";
        // La fila se confirma antes de crear el trabajo: la CSR del nodo puede llegar de inmediato.
        transaction.executeWithoutResult(tx -> open(rotationId, nodeId, jobId, trigger, actor));
        try {
            jobs.createPlain(jobId, nodeId, mapper.writeValueAsString(jobDocument(rotationId, nodeId)));
        } catch (RuntimeException e) {
            LOG.warn("No se pudo crear el trabajo de rotación {}", rotationId, e);
            transaction.executeWithoutResult(tx -> store.lockRotation(rotationId, nodeId)
                    .ifPresent(r -> close(r, "failed", "issue_failed", null)));
            throw FleetError.unavailable();
        }
        return store.rotation(rotationId, nodeId).orElseThrow();
    }

    private void open(UUID rotationId, UUID nodeId, String jobId, String trigger, UUID actor) {
        NodeState node = jdbc.sql("SELECT status, link_state FROM node WHERE node_id = ? FOR UPDATE").param(nodeId)
                .query((rs, n) -> new NodeState(rs.getString(1), rs.getString(2))).optional().orElseThrow(FleetError::notFound);
        if ("retired".equals(node.status())) {
            throw FleetError.conflict("node_retired");
        }
        if (store.openRotation(nodeId).isPresent()) {
            throw FleetError.conflict("rotation_in_progress");
        }
        if (actor != null && !"online".equals(node.linkState())) {
            throw FleetError.conflict("node_offline");
        }
        String current = store.active(nodeId).orElseThrow(FleetError::notFound).certificateId();
        store.insertRotation(rotationId, nodeId, current, jobId, trigger, actor, clock.instant());
        Map<String, Object> detail = Map.of("rotation_id", rotationId.toString(), "trigger", trigger);
        if (actor == null) {
            audit.system("node.certificate_rotation", "node", nodeId, spaceOf(nodeId), detail);
        } else {
            audit.user("node.certificate_rotation", "node", nodeId, spaceOf(nodeId), actor, detail);
        }
    }

    private static Map<String, Object> jobDocument(UUID rotationId, UUID nodeId) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("v", 1);
        document.put("operation", "rotate_certificate");
        document.put("rotation_id", rotationId.toString());
        document.put("key_algorithm", "ec_p256");
        document.put("subject_cn", nodeId.toString());
        return document;
    }

    /**
     * El nodo informa que ya conectó con el certificado nuevo (evento {@code certificate_rotated}): recién entonces se revoca el
     * anterior. Un informe de una rotación cerrada o de otro certificado no cambia nada.
     */
    void confirm(UUID nodeId, UUID rotationId, String certificateId) {
        Optional<CertificateStore.Rotation> found = store.lockRotation(rotationId, nodeId)
                .filter(r -> "issued".equals(r.status()) && r.newCertificateId().equals(certificateId));
        if (found.isEmpty()) {
            LOG.warn("Confirmación de rotación sin efecto: nodo {} rotación {}", nodeId, rotationId);
            return;
        }
        CertificateStore.Rotation rotation = found.get();
        // El anterior deja de estar activo antes de activar el nuevo: solo puede haber uno activo por nodo.
        retirement.retire(nodeId, rotation.oldCertificateId(), "rotated");
        store.activate(certificateId, clock.instant());
        store.finish(rotationId, "succeeded", null, clock.instant());
        jdbc.sql("""
                UPDATE node SET cert_notice_days = NULL,
                    cert_not_after = (SELECT not_after FROM node_certificate WHERE certificate_id = :cert)
                WHERE node_id = :node
                """).param("cert", certificateId).param("node", nodeId).update();
        audit.system("node.certificate_rotated", "node", nodeId, spaceOf(nodeId), Map.of("rotation_id", rotationId.toString()));
        meters.counter("devices.cert.rotation", "result", "succeeded").increment();
        events.publishEvent(new CertificateRotated(nodeId, rotation.oldCertificateId(), certificateId));
    }

    /**
     * Cierra sin éxito una rotación bloqueada ({@code failed} con código, o {@code expired} si el nodo nunca la tomó): revoca el
     * certificado nuevo si se llegó a emitir y cancela el trabajo; el anterior no se toca (R6). {@code issued} es un certificado emitido
     * que la fila aún no refleja.
     */
    void close(CertificateStore.Rotation rotation, String status, String code, String issued) {
        if (!rotation.open()) {
            return;
        }
        String fresh = issued != null ? issued : rotation.newCertificateId();
        if (fresh != null) {
            retirement.retire(rotation.nodeId(), fresh, "rotation_failed");
        }
        store.finish(rotation.rotationId(), status, "failed".equals(status) ? code : null, clock.instant());
        try {
            jobs.cancel(rotation.jobId());
        } catch (RuntimeException e) {
            // El plazo del trabajo lo cierra igual; la rotación ya quedó cerrada y el certificado anterior sigue activo.
            LOG.warn("No se pudo cancelar el trabajo de la rotación {}", rotation.rotationId(), e);
        }
        audit.system("node.certificate_rotation_failed", "node", rotation.nodeId(), spaceOf(rotation.nodeId()),
                Map.of("rotation_id", rotation.rotationId().toString(), "code", code));
        meters.counter("devices.cert.rotation", "result", status).increment();
        events.publishEvent(new CertificateRotationFailed(rotation.nodeId(), rotation.rotationId(), code));
    }

    private UUID spaceOf(UUID nodeId) {
        return jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId)
                .query(UUID.class).optional().orElse(null);
    }
}
