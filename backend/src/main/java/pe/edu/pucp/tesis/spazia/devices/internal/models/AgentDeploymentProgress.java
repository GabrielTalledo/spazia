package pe.edu.pucp.tesis.spazia.devices.internal.models;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;

/**
 * Avance de una actualización del agente (FE-57, SPEC-023 R13, R18): un trabajo {@code update_agent} por etapa; cualquier falla en la
 * primera (canario) aborta, y en las siguientes aborta la proporción de fallas igual o mayor que el umbral.
 */
@Component
class AgentDeploymentProgress {

    private static final Logger LOG = LoggerFactory.getLogger(AgentDeploymentProgress.class);
    private static final String OPERATION = "update_agent";
    private static final Set<String> FAILURES = Set.of("failed", "rolled_back", "rejected", "expired");

    record Node(UUID nodeId, int stage, String jobId, String status) {

        boolean finished() {
            return RolloutStore.FINISHED.contains(status);
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final ReleaseStore releases;
    private final RolloutJobs jobs;
    private final JobsGateway gateway;
    private final ModelProperties props;
    private final AuditTrail audit;
    private final MeterRegistry meters;
    private final Clock clock;

    AgentDeploymentProgress(JdbcClient jdbc, TransactionTemplate transaction, ReleaseStore releases, RolloutJobs jobs,
                            JobsGateway gateway, ModelProperties props, AuditTrail audit, MeterRegistry meters, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.releases = releases;
        this.jobs = jobs;
        this.gateway = gateway;
        this.props = props;
        this.audit = audit;
        this.meters = meters;
        this.clock = clock;
    }

    List<Node> nodes(UUID deploymentId) {
        return jdbc.sql("""
                SELECT node_id, stage, job_id, status FROM agent_deployment_node WHERE agent_deployment_id = ? ORDER BY stage, node_id
                """).param(deploymentId)
                .query((rs, n) -> new Node(rs.getObject("node_id", UUID.class), rs.getInt("stage"), rs.getString("job_id"),
                        rs.getString("status")))
                .list();
    }

    void startStage(UUID deploymentId, UUID releaseId, int stage, List<UUID> nodeIds) {
        String jobId = "tesis-spazia-" + deploymentId + "-a" + stage;
        jdbc.sql("UPDATE agent_deployment_node SET job_id = ? WHERE agent_deployment_id = ? AND stage = ?")
                .params(jobId, deploymentId, stage).update();
        jobs.create(jobId, OPERATION, stage, releases.get(ReleaseKind.AGENT, releaseId), nodeIds);
        LOG.info("Actualización del agente: etapa {} agent_deployment_id={} job_id={}", stage, deploymentId, jobId);
    }

    /** Atiende cada despliegue abierto; con {@code askJobs} consulta Jobs además de los eventos de falla ya ingeridos. */
    void refresh(boolean askJobs) {
        List<UUID> open = jdbc.sql("SELECT agent_deployment_id FROM agent_deployment WHERE finished_at IS NULL ORDER BY created_at")
                .query(UUID.class).list();
        for (UUID id : open) {
            try {
                transaction.executeWithoutResult(tx -> jdbc.sql("""
                        SELECT agent_release_id FROM agent_deployment WHERE agent_deployment_id = ? AND finished_at IS NULL
                        FOR UPDATE SKIP LOCKED
                        """).param(id).query(UUID.class).optional().ifPresent(releaseId -> {
                    applyFailureEvents(id, releaseId);
                    if (askJobs) {
                        applyExecutions(id);
                    }
                    advance(id, releaseId);
                }));
            } catch (RuntimeException e) {
                // Un despliegue con error no detiene los demás; se reintenta en la siguiente pasada.
                LOG.warn("No se pudo actualizar el despliegue del agente agent_deployment_id={}", id, e);
            }
        }
    }

    private void applyExecutions(UUID deploymentId) {
        for (Node node : nodes(deploymentId)) {
            if (node.jobId() == null || node.finished()) {
                continue;
            }
            gateway.execution(node.jobId(), node.nodeId()).ifPresent(e -> {
                String code = e.code().orElse(null);
                String status = switch (e.status()) {
                    case "QUEUED" -> "pending";
                    case "IN_PROGRESS" -> "deploying";
                    case "SUCCEEDED" -> "active";
                    case "REJECTED" -> "rejected";
                    case "FAILED" -> "rolled_back".equals(RolloutProgress.failureStatus(code)) ? "rolled_back" : "failed";
                    case "TIMED_OUT" -> "expired";
                    default -> "aborted";
                };
                transition(deploymentId, node, status, code);
            });
        }
    }

    private void applyFailureEvents(UUID deploymentId, UUID releaseId) {
        String version = releases.get(ReleaseKind.AGENT, releaseId).version();
        for (Node node : nodes(deploymentId)) {
            if (node.finished()) {
                continue;
            }
            jdbc.sql("""
                    SELECT coalesce(e.payload->'detail'->>'code', '') FROM node_event e
                    JOIN agent_deployment d ON d.agent_deployment_id = :id
                    WHERE e.node_id = :node AND e.kind = 'deploy_failed' AND e.received_at >= d.created_at
                      AND e.payload->'detail'->>'version' = :version AND e.payload->'detail'->>'operation' = :operation
                    ORDER BY e.received_at DESC LIMIT 1
                    """).param("id", deploymentId).param("node", node.nodeId()).param("version", version).param("operation", OPERATION)
                    .query(String.class).optional()
                    .ifPresent(code -> transition(deploymentId, node, RolloutProgress.failureStatus(code), code));
        }
    }

    private void transition(UUID deploymentId, Node node, String status, String code) {
        if (status.equals(node.status())) {
            return;
        }
        OffsetDateTime finishedAt = RolloutStore.FINISHED.contains(status) ? clock.instant().atOffset(ZoneOffset.UTC) : null;
        jdbc.sql("""
                UPDATE agent_deployment_node SET status = :status, result_code = :code, finished_at = :at
                WHERE agent_deployment_id = :id AND node_id = :node
                """).param("status", status).param("code", code, java.sql.Types.VARCHAR)
                .param("at", finishedAt, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", deploymentId).param("node", node.nodeId()).update();
    }

    private void advance(UUID deploymentId, UUID releaseId) {
        List<Node> all = nodes(deploymentId);
        int current = all.stream().filter(n -> n.jobId() != null).mapToInt(Node::stage).max().orElse(1);
        List<Node> stage = all.stream().filter(n -> n.stage() == current).toList();
        long failed = stage.stream().filter(n -> FAILURES.contains(n.status())).count();
        boolean tooMany = failed > 0 && (current == 1 || (double) failed / stage.size() >= props.jobs().abortThreshold());
        boolean cancelled = current == 1 && stage.stream().anyMatch(n -> "aborted".equals(n.status()));
        if (tooMany || cancelled) {
            abort(deploymentId, all, stage);
        } else if (stage.stream().allMatch(Node::finished)) {
            List<UUID> next = all.stream().filter(n -> n.stage() == current + 1).map(Node::nodeId).toList();
            if (!next.isEmpty()) {
                startStage(deploymentId, releaseId, current + 1, next);
            } else {
                boolean healthy = all.stream().noneMatch(n -> "aborted".equals(n.status()));
                finish(deploymentId, healthy ? "succeeded" : "failed");
            }
        }
    }

    /** Cancela el trabajo en curso y deja {@code aborted} lo no terminado: esos nodos conservan su agente. */
    private void abort(UUID deploymentId, List<Node> all, List<Node> stage) {
        stage.stream().filter(n -> !n.finished()).map(Node::jobId).findFirst().ifPresent(gateway::cancel);
        List<Node> pending = all.stream().filter(n -> !n.finished()).toList();
        pending.forEach(n -> transition(deploymentId, n, "aborted", null));
        finish(deploymentId, "aborted");
        audit.system("agent_deployment.abort", "agent_deployment", deploymentId, null,
                Map.of("node_ids", pending.stream().map(n -> n.nodeId().toString()).toList()));
    }

    private void finish(UUID deploymentId, String state) {
        jdbc.sql("UPDATE agent_deployment SET state = ?, finished_at = ? WHERE agent_deployment_id = ?")
                .params(state, clock.instant().atOffset(ZoneOffset.UTC), deploymentId).update();
        meters.counter("spazia_agent_deployments_total", "state", state).increment();
        LOG.info("Actualización del agente terminada agent_deployment_id={} estado={}", deploymentId, state);
    }
}
