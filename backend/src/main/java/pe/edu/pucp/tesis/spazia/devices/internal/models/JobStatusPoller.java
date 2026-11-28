package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sondeo de <i>Jobs</i> cada 30 s, solo con <i>rollouts</i> abiertos (SPEC-023 §2.1 F), y cierre anticipado con el evento
 * {@code deploy_failed} que la ingesta ya guardó (§2.3). Cada <i>rollout</i> se bloquea, así que las réplicas no se pisan.
 */
@Component
class JobStatusPoller {

    private static final Logger LOG = LoggerFactory.getLogger(JobStatusPoller.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final RolloutStore rollouts;
    private final RolloutProgress progress;
    private final JobsGateway gateway;
    private final AgentDeploymentProgress agents;
    private final boolean enabled;

    JobStatusPoller(JdbcClient jdbc, TransactionTemplate transaction, RolloutStore rollouts, RolloutProgress progress,
                    JobsGateway gateway, AgentDeploymentProgress agents,
                    @Value("${spazia.devices.models.jobs.poller-enabled:true}") boolean enabled) {
        this.agents = agents;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.rollouts = rollouts;
        this.progress = progress;
        this.gateway = gateway;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${spazia.devices.models.jobs.poll-interval-ms:30000}", initialDelay = 20000)
    void scheduledPoll() {
        if (enabled) {
            poll();
        }
    }

    @Scheduled(fixedDelayString = "${spazia.devices.models.jobs.event-check-interval-ms:5000}", initialDelay = 9000)
    void scheduledEventCheck() {
        if (enabled) {
            eachOpen(this::applyFailureEvents);
            agents.refresh(false);
        }
    }

    void poll() {
        agents.refresh(true);
        eachOpen(rollout -> {
            applyFailureEvents(rollout);
            for (RolloutStore.Deployment d : rollouts.deployments(rollout.rolloutId())) {
                String jobId = d.stage() == 1 ? rollout.canaryJobId() : rollout.restJobId();
                if (jobId != null && !d.finished()) {
                    gateway.execution(jobId, d.nodeId()).ifPresent(e -> progress.apply(rollout, d, e));
                }
            }
        });
    }

    private void eachOpen(java.util.function.Consumer<RolloutStore.Rollout> work) {
        for (UUID id : rollouts.open()) {
            try {
                transaction.executeWithoutResult(tx -> rollouts.lock(id, true).filter(RolloutStore.Rollout::open).ifPresent(r -> {
                    work.accept(r);
                    progress.advance(r);
                }));
            } catch (RuntimeException e) {
                // Un rollout con error no detiene los demás; se reintenta en la siguiente pasada.
                LOG.warn("No se pudo actualizar el despliegue rollout_id={}", id, e);
            }
        }
    }

    private record Failure(String code, String detail) {
    }

    private void applyFailureEvents(RolloutStore.Rollout rollout) {
        for (RolloutStore.Deployment d : rollouts.deployments(rollout.rolloutId())) {
            if (!d.finished()) {
                failureOf(rollout, d).forEach(f -> progress.transition(rollout, d, RolloutProgress.failureStatus(f.code()), f.code(),
                        f.detail()));
            }
        }
    }

    private List<Failure> failureOf(RolloutStore.Rollout rollout, RolloutStore.Deployment d) {
        return jdbc.sql("""
                SELECT e.payload->'detail'->>'code', e.payload->'detail'->>'detail' FROM node_event e
                JOIN model_version m ON m.model_version_id = :model
                WHERE e.node_id = :node AND e.kind = 'deploy_failed' AND e.received_at >= :since
                  AND e.payload->'detail'->>'version' = m.version AND e.payload->'detail'->>'operation' = :operation
                ORDER BY e.received_at DESC LIMIT 1
                """).param("model", d.modelVersionId()).param("node", d.nodeId())
                .param("since", d.requestedAt().atOffset(ZoneOffset.UTC))
                .param("operation", rollout.operation())
                .query((rs, n) -> new Failure(rs.getString(1), rs.getString(2))).list();
    }
}
