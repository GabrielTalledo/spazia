package pe.edu.pucp.tesis.spazia.devices.internal.models;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.AgentDeploymentAborted;

/**
 * Avance de una actualización del agente por etapas (FE-57; SPEC-023 R13, R18; SPEC-027 R8 a R12): un trabajo {@code update_agent}
 * por etapa. Cualquier falla en la primera (grupo de prueba) aborta; en las siguientes aborta que fallen el 10 % o más de los nodos
 * de la etapa ({@code failed}, {@code rejected}, {@code expired} o {@code rolled_back}), con {@code abort_reason = failure_ratio} y
 * los trabajos abiertos cancelados. La etapa siguiente solo inicia si la anterior terminó {@code succeeded}; con promoción
 * {@code manual} el despliegue espera en {@code awaiting_promotion}.
 */
@Component
class AgentDeploymentProgress {

    private static final Logger LOG = LoggerFactory.getLogger(AgentDeploymentProgress.class);
    private static final String OPERATION = "update_agent";
    static final Set<String> FAILURES = Set.of("failed", "rolled_back", "rejected", "expired");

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
    private final ApplicationEventPublisher events;
    private final Clock clock;

    AgentDeploymentProgress(JdbcClient jdbc, TransactionTemplate transaction, ReleaseStore releases, RolloutJobs jobs,
                            JobsGateway gateway, ModelProperties props, AuditTrail audit, MeterRegistry meters,
                            ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.releases = releases;
        this.jobs = jobs;
        this.gateway = gateway;
        this.props = props;
        this.audit = audit;
        this.meters = meters;
        this.events = events;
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

    /** Crea el trabajo de la etapa: sus nodos pasan a {@code sent} (QUEUED, R12) y la etapa a {@code in_progress}. */
    void startStage(UUID deploymentId, UUID releaseId, int stage, List<UUID> nodeIds) {
        String jobId = "tesis-spazia-" + deploymentId + "-a" + stage;
        jdbc.sql("UPDATE agent_deployment_node SET job_id = ?, status = 'sent' WHERE agent_deployment_id = ? AND stage = ?")
                .params(jobId, deploymentId, stage).update();
        jdbc.sql("""
                INSERT INTO agent_deployment_stage (agent_deployment_id, stage, job_id, status, total_count, started_at)
                VALUES (:id, :stage, :job, 'in_progress', :total, :at)
                ON CONFLICT (agent_deployment_id, stage) DO UPDATE SET job_id = :job, status = 'in_progress', started_at = :at
                """).param("id", deploymentId).param("stage", stage).param("job", jobId).param("total", nodeIds.size())
                .param("at", now()).update();
        jdbc.sql("UPDATE agent_deployment SET current_stage = ?, state = 'in_progress' WHERE agent_deployment_id = ?")
                .params(stage, deploymentId).update();
        jobs.create(jobId, OPERATION, stage, releases.get(ReleaseKind.AGENT, releaseId), nodeIds);
        LOG.info("Actualización del agente: etapa {} agent_deployment_id={} job_id={}", stage, deploymentId, jobId);
    }

    /** Atiende cada despliegue en curso; con {@code askJobs} consulta Jobs además de los eventos de falla ya ingeridos. */
    void refresh(boolean askJobs) {
        List<UUID> open = jdbc.sql("""
                SELECT agent_deployment_id FROM agent_deployment WHERE finished_at IS NULL AND state <> 'awaiting_promotion'
                ORDER BY created_at
                """).query(UUID.class).list();
        for (UUID id : open) {
            try {
                transaction.executeWithoutResult(tx -> lock(id, true).ifPresent(releaseId -> {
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

    /** Bloquea el despliegue abierto y devuelve su versión; con {@code skip} no espera a otra transacción. */
    Optional<UUID> lock(UUID deploymentId, boolean skip) {
        return jdbc.sql("SELECT agent_release_id FROM agent_deployment WHERE agent_deployment_id = ? AND finished_at IS NULL FOR UPDATE"
                        + (skip ? " SKIP LOCKED" : ""))
                .param(deploymentId).query(UUID.class).optional();
    }

    private void applyExecutions(UUID deploymentId) {
        for (Node node : nodes(deploymentId)) {
            if (node.jobId() == null || node.finished()) {
                continue;
            }
            gateway.execution(node.jobId(), node.nodeId()).ifPresent(e -> {
                String code = e.code().orElse(null);
                transition(deploymentId, node, status(e.status(), code), code);
            });
        }
    }

    /** R12: vocabulario de D-07. El regreso del agente a su versión anterior se guarda {@code rolled_back} (falla de R9). */
    static String status(String jobsStatus, String code) {
        return switch (jobsStatus) {
            case "QUEUED" -> "sent";
            case "IN_PROGRESS" -> "executing";
            case "SUCCEEDED" -> "active";
            case "REJECTED" -> "rejected";
            case "FAILED" -> "rolled_back".equals(RolloutProgress.failureStatus(code)) ? "rolled_back" : "failed";
            case "TIMED_OUT" -> "expired";
            default -> "aborted";
        };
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
        OffsetDateTime finishedAt = RolloutStore.FINISHED.contains(status) ? now() : null;
        jdbc.sql("""
                UPDATE agent_deployment_node SET status = :status, result_code = :code, finished_at = :at
                WHERE agent_deployment_id = :id AND node_id = :node
                """).param("status", status).param("code", code, java.sql.Types.VARCHAR)
                .param("at", finishedAt, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", deploymentId).param("node", node.nodeId()).update();
    }

    private int currentStage(UUID deploymentId, List<Node> all) {
        Integer stored = jdbc.sql("SELECT current_stage FROM agent_deployment WHERE agent_deployment_id = ?").param(deploymentId)
                .query((rs, n) -> (Integer) rs.getObject(1, Integer.class)).single();
        // Despliegues de F4 sin current_stage: la etapa más alta con trabajo creado.
        return stored != null ? stored : all.stream().filter(n -> n.jobId() != null).mapToInt(Node::stage).max().orElse(1);
    }

    private void advance(UUID deploymentId, UUID releaseId) {
        List<Node> all = nodes(deploymentId);
        int current = currentStage(deploymentId, all);
        List<Node> stage = all.stream().filter(n -> n.stage() == current).toList();
        long failed = stage.stream().filter(n -> FAILURES.contains(n.status())).count();
        jdbc.sql("UPDATE agent_deployment_stage SET failed_count = ? WHERE agent_deployment_id = ? AND stage = ?")
                .params((int) failed, deploymentId, current).update();
        // R9: failed_count * 100 >= abort_threshold_pct * total_count; en el grupo de prueba basta una falla (SPEC-023 R13).
        long thresholdPct = Math.round(props.jobs().abortThreshold() * 100);
        boolean tooMany = failed > 0 && (current == 1 || failed * 100 >= thresholdPct * stage.size());
        boolean cancelled = current == 1 && stage.stream().anyMatch(n -> "aborted".equals(n.status()));
        if (tooMany || cancelled) {
            abort(deploymentId, tooMany ? "failure_ratio" : "manual", null);
        } else if (stage.stream().allMatch(Node::finished)) {
            closeStage(deploymentId, current, "succeeded");
            List<UUID> next = all.stream().filter(n -> n.stage() == current + 1).map(Node::nodeId).toList();
            if (next.isEmpty()) {
                boolean healthy = all.stream().noneMatch(n -> "aborted".equals(n.status()));
                finish(deploymentId, healthy ? "succeeded" : "failed", null);
            } else if (manual(deploymentId)) {
                jdbc.sql("UPDATE agent_deployment SET state = 'awaiting_promotion' WHERE agent_deployment_id = ?").param(deploymentId)
                        .update();
                LOG.info("Actualización del agente en espera de promoción agent_deployment_id={} etapa={}", deploymentId, current);
            } else {
                startStage(deploymentId, releaseId, current + 1, next);
            }
        }
    }

    /** R11: inicia la etapa siguiente de un despliegue en {@code awaiting_promotion}; el llamador ya tiene el bloqueo. */
    void promote(UUID deploymentId, UUID releaseId) {
        List<Node> all = nodes(deploymentId);
        int current = currentStage(deploymentId, all);
        List<UUID> next = all.stream().filter(n -> n.stage() == current + 1).map(Node::nodeId).toList();
        startStage(deploymentId, releaseId, current + 1, next);
    }

    private boolean manual(UUID deploymentId) {
        return "manual".equals(jdbc.sql("SELECT promotion FROM agent_deployment WHERE agent_deployment_id = ?").param(deploymentId)
                .query(String.class).single());
    }

    /**
     * Cancela los trabajos abiertos y deja {@code aborted} lo no terminado: esos nodos conservan su agente. {@code actor} nulo =
     * aborto automático (R9); con actor, aborto del {@code admin} (R11). El llamador ya tiene el bloqueo del despliegue. Solo se
     * cierra la etapa en curso; las que nunca empezaron quedan {@code pending}, sin inicio ni fin (ck_agent_deployment_stage_started).
     */
    void abort(UUID deploymentId, String reason, UUID actor) {
        List<Node> all = nodes(deploymentId);
        all.stream().filter(n -> n.jobId() != null && !n.finished()).map(Node::jobId).distinct().forEach(gateway::cancel);
        List<Node> pending = all.stream().filter(n -> !n.finished()).toList();
        pending.forEach(n -> transition(deploymentId, n, "aborted", null));
        closeStage(deploymentId, currentStage(deploymentId, all), "failure_ratio".equals(reason) ? "failed" : "aborted");
        finish(deploymentId, "aborted", reason);
        Map<String, Object> detail = Map.of("reason", reason, "node_ids", pending.stream().map(n -> n.nodeId().toString()).toList());
        if (actor == null) {
            audit.system("agent_deployment.abort", "agent_deployment", deploymentId, null, detail);
        } else {
            audit.user("agent_deployment.abort", "agent_deployment", deploymentId, null, actor, detail);
        }
        events.publishEvent(new AgentDeploymentAborted(deploymentId, reason));
    }

    private void closeStage(UUID deploymentId, int stage, String status) {
        jdbc.sql("""
                UPDATE agent_deployment_stage SET status = ?, finished_at = ?
                WHERE agent_deployment_id = ? AND stage = ? AND status = 'in_progress'
                """).params(status, now(), deploymentId, stage).update();
    }

    private void finish(UUID deploymentId, String state, String abortReason) {
        jdbc.sql("UPDATE agent_deployment SET state = :state, abort_reason = :reason, finished_at = :at WHERE agent_deployment_id = :id")
                .param("state", state).param("reason", abortReason, java.sql.Types.VARCHAR).param("at", now()).param("id", deploymentId)
                .update();
        meters.counter("spazia_agent_deployments_total", "state", state).increment();
        meters.counter("devices.agent.deployment", "state", state).increment();
        LOG.info("Actualización del agente terminada agent_deployment_id={} estado={}", deploymentId, state);
    }

    private OffsetDateTime now() {
        return clock.instant().atOffset(ZoneOffset.UTC);
    }
}
