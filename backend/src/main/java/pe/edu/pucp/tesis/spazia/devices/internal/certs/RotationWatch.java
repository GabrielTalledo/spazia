package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeEventReceived;
import pe.edu.pucp.tesis.spazia.devices.internal.models.JobsGateway;

/**
 * Seguimiento de las rotaciones abiertas (FE-54, SPEC-027 R5, R6, ADR-0028): la confirmación llega como evento del nodo y las fallas,
 * por el estado de su trabajo. Un trabajo exitoso sin confirmación no cierra nada: revocar sin ese informe podría dejar al nodo sin
 * conexión (INV-12).
 */
@Component
class RotationWatch {

    private static final Logger LOG = LoggerFactory.getLogger(RotationWatch.class);
    /** Plazo para que el nodo tome el trabajo; el de ejecución lo fija el propio trabajo. */
    private static final Duration PICKUP_LIMIT = Duration.ofMinutes(30);
    private static final Set<String> NODE_CODES = Set.of("csr_invalid", "connect_failed", "timeout", "issue_failed");

    private final CertificateStore store;
    private final RotationService rotations;
    private final JobsGateway jobs;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final boolean enabled;

    RotationWatch(CertificateStore store, RotationService rotations, JobsGateway jobs, TransactionTemplate transaction, Clock clock,
                  @Value("${spazia.devices.models.jobs.poller-enabled:true}") boolean enabled) {
        this.store = store;
        this.rotations = rotations;
        this.jobs = jobs;
        this.transaction = transaction;
        this.clock = clock;
        this.enabled = enabled;
    }

    /** Corre dentro de la transacción del mensaje que trajo el evento: si algo falla, el mensaje se reintenta. */
    @EventListener
    void on(NodeEventReceived event) {
        if ("certificate_rotated".equals(event.code())) {
            rotations.confirm(event.nodeId(), UUID.fromString(event.detail().path("rotation_id").asString()),
                    event.detail().path("certificate_id").asString());
        }
    }

    @Scheduled(fixedDelayString = "${spazia.devices.models.jobs.poll-interval-ms:30000}", initialDelay = 25000)
    void scheduledPoll() {
        if (enabled) {
            poll();
        }
    }

    void poll() {
        for (CertificateStore.Rotation open : store.openRotations()) {
            try {
                transaction.executeWithoutResult(tx -> store.lockRotation(open.rotationId(), open.nodeId())
                        .filter(CertificateStore.Rotation::open).ifPresent(this::check));
            } catch (RuntimeException e) {
                // Una rotación con error no detiene las demás; se revisa en la siguiente pasada.
                LOG.warn("No se pudo revisar la rotación {}", open.rotationId(), e);
            }
        }
    }

    private void check(CertificateStore.Rotation rotation) {
        Optional<JobsGateway.Execution> execution = jobs.execution(rotation.jobId(), rotation.nodeId());
        switch (execution.map(JobsGateway.Execution::status).orElse("QUEUED")) {
            case "FAILED", "REJECTED" -> {
                String code = execution.flatMap(JobsGateway.Execution::code).filter(NODE_CODES::contains).orElse("connect_failed");
                rotations.close(rotation, "failed", code, null);
            }
            case "TIMED_OUT", "CANCELED", "REMOVED" -> rotations.close(rotation, "failed", "timeout", null);
            case "QUEUED" -> {
                if (rotation.createdAt().plus(PICKUP_LIMIT).isBefore(clock.instant())) {
                    boolean untouched = "requested".equals(rotation.status());
                    rotations.close(rotation, untouched ? "expired" : "failed", "timeout", null);
                }
            }
            default -> {
                // En curso o terminado sin confirmación: se espera el evento del nodo o el plazo del trabajo.
            }
        }
    }
}
