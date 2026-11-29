package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.NodeDecommissioned;

/**
 * Cierra las ejecuciones abiertas de un nodo dado de baja (FE-53, SPEC-027 R1): las filas quedan {@code aborted} con
 * {@code decommissioned}, que no cuenta como falla de la etapa, y la ejecución del trabajo se cancela solo para ese nodo.
 */
@Component
class DecommissionedNodeDeployments {

    static final String CODE = "decommissioned";
    private static final Logger LOG = LoggerFactory.getLogger(DecommissionedNodeDeployments.class);

    private final JdbcClient jdbc;
    private final RolloutStore rollouts;
    private final RolloutProgress progress;
    private final JobsGateway gateway;
    private final Clock clock;

    DecommissionedNodeDeployments(JdbcClient jdbc, RolloutStore rollouts, RolloutProgress progress, JobsGateway gateway, Clock clock) {
        this.jdbc = jdbc;
        this.rollouts = rollouts;
        this.progress = progress;
        this.gateway = gateway;
        this.clock = clock;
    }

    /** Corre en la transacción de la baja. */
    @EventListener
    void on(NodeDecommissioned event) {
        closeAgentRows(event.nodeId());
        closeModelRows(event.nodeId());
    }

    private void closeAgentRows(UUID nodeId) {
        List<String> jobs = jdbc.sql("""
                UPDATE agent_deployment_node n SET status = 'aborted', result_code = :code, finished_at = :at
                FROM agent_deployment d
                WHERE d.agent_deployment_id = n.agent_deployment_id AND d.finished_at IS NULL AND n.node_id = :node
                    AND n.finished_at IS NULL
                RETURNING n.job_id
                """).param("code", CODE).param("at", clock.instant().atOffset(ZoneOffset.UTC)).param("node", nodeId)
                .query((rs, i) -> rs.getString(1)).list();
        jobs.stream().filter(Objects::nonNull).forEach(job -> cancel(job, nodeId));
    }

    private void closeModelRows(UUID nodeId) {
        List<UUID> ids = jdbc.sql("""
                SELECT DISTINCT d.rollout_id FROM model_deployment d JOIN model_rollout r ON r.rollout_id = d.rollout_id
                WHERE d.node_id = ? AND r.finished_at IS NULL
                """).param(nodeId).query(UUID.class).list();
        for (UUID id : ids) {
            rollouts.lock(id, false).ifPresent(rollout -> rollouts.deployments(id).stream()
                    .filter(d -> d.nodeId().equals(nodeId) && !d.finished())
                    .forEach(d -> {
                        progress.transition(rollout, d, "aborted", CODE, "El nodo se dio de baja.");
                        String job = d.stage() == 1 ? rollout.canaryJobId() : rollout.restJobId();
                        if (job != null) {
                            cancel(job, nodeId);
                        }
                    }));
        }
    }

    /** La baja no depende del servicio de trabajos: un nodo revocado ya no puede ejecutarlos. */
    private void cancel(String jobId, UUID nodeId) {
        try {
            gateway.cancelExecution(jobId, nodeId);
        } catch (RuntimeException e) {
            LOG.warn("No se pudo cancelar la ejecución job_id={} del nodo {}", jobId, nodeId, e);
        }
    }
}
