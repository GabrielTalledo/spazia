package pe.edu.pucp.tesis.spazia.devices.internal.models;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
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
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.ModelDeploymentFinished;

/**
 * Avance de un <i>rollout</i> (SPEC-023 R6, R7, R13; INV-12, CP-38): refleja el estado de cada ejecución, pasa del canario al resto solo
 * si el canario queda sano y aborta con 10 % de fallas o más. Se usa siempre dentro de una transacción con el <i>rollout</i> bloqueado.
 */
@Component
class RolloutProgress {

    private static final Logger LOG = LoggerFactory.getLogger(RolloutProgress.class);
    private static final Set<String> FAILURES = Set.of("failed", "rolled_back", "rejected", "expired");
    private static final Set<String> ROLLED_BACK = Set.of("rolled_back", "health_timeout");
    private static final Set<String> REJECTIONS = Set.of("unsigned_manifest", "signature_invalid", "hash_mismatch",
            "counter_not_monotonic", "kind_mismatch", "target_mismatch", "agent_too_old", "rollback_not_previous");

    private final JdbcClient jdbc;
    private final RolloutStore rollouts;
    private final ReleaseStore releases;
    private final RolloutJobs jobs;
    private final JobsGateway gateway;
    private final ModelProperties props;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;
    private final Clock clock;

    RolloutProgress(JdbcClient jdbc, RolloutStore rollouts, ReleaseStore releases, RolloutJobs jobs, JobsGateway gateway,
                    ModelProperties props, AuditTrail audit, ApplicationEventPublisher events, MeterRegistry meters, Clock clock) {
        this.jdbc = jdbc;
        this.rollouts = rollouts;
        this.releases = releases;
        this.jobs = jobs;
        this.gateway = gateway;
        this.props = props;
        this.audit = audit;
        this.events = events;
        this.meters = meters;
        this.clock = clock;
    }

    Optional<UUID> spaceOf(UUID nodeId) {
        return jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId)
                .query(UUID.class).optional();
    }

    /** Código que informa el nodo en una ejecución fallida: decide entre rechazada, revertida o fallida. */
    static String failureStatus(String code) {
        if (code != null && ROLLED_BACK.contains(code)) {
            return "rolled_back";
        }
        return code != null && REJECTIONS.contains(code) ? "rejected" : "failed";
    }

    void apply(RolloutStore.Rollout rollout, RolloutStore.Deployment deployment, JobsGateway.Execution execution) {
        String code = execution.code().orElse(null);
        String status = switch (execution.status()) {
            case "QUEUED" -> "pending";
            case "IN_PROGRESS" -> "deploying";
            case "SUCCEEDED" -> "active";
            case "REJECTED" -> "rejected";
            case "FAILED" -> code != null && ROLLED_BACK.contains(code) ? "rolled_back" : "failed";
            case "TIMED_OUT" -> "expired";
            default -> "aborted";
        };
        jdbc.sql("UPDATE model_deployment SET job_execution_status = ? WHERE model_deployment_id = ?")
                .params(execution.status(), deployment.deploymentId()).update();
        transition(rollout, deployment, status, code, execution.detail().orElse(null));
    }

    void transition(RolloutStore.Rollout rollout, RolloutStore.Deployment deployment, String status, String code, String detail) {
        if (status.equals(deployment.status())) {
            return;
        }
        boolean finished = RolloutStore.FINISHED.contains(status);
        Instant now = clock.instant();
        if ("active".equals(status)) {
            // Una sola versión activa por nodo: la anterior pasa a superseded antes de activar la nueva.
            jdbc.sql("UPDATE model_deployment SET status = 'superseded' WHERE node_id = ? AND status = 'active'")
                    .param(deployment.nodeId()).update();
            jdbc.sql("UPDATE node SET model_version_id = ?, updated_at = ? WHERE node_id = ?")
                    .params(deployment.modelVersionId(), now.atOffset(ZoneOffset.UTC), deployment.nodeId()).update();
        }
        jdbc.sql("""
                UPDATE model_deployment SET status = :status, result_code = :code, detail = :detail, finished_at = :at
                WHERE model_deployment_id = :id
                """).param("status", status).param("code", code, java.sql.Types.VARCHAR).param("detail", detail, java.sql.Types.VARCHAR)
                .param("at", finished ? now.atOffset(ZoneOffset.UTC) : null, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", deployment.deploymentId()).update();
        if (finished) {
            meters.counter("spazia_model_deployments_total", "status", status, "result_code", code == null ? "none" : code)
                    .increment();
            events.publishEvent(new ModelDeploymentFinished(rollout.rolloutId(), deployment.modelVersionId(), deployment.nodeId(),
                    spaceOf(deployment.nodeId()), status, Optional.ofNullable(code), now));
        }
    }

    /** Decide el siguiente paso del <i>rollout</i> con los estados ya reflejados. */
    void advance(RolloutStore.Rollout rollout) {
        List<RolloutStore.Deployment> all = rollouts.deployments(rollout.rolloutId());
        if ("canary".equals(rollout.state())) {
            advanceCanary(rollout, all);
            return;
        }
        List<RolloutStore.Deployment> rest = all.stream().filter(d -> d.stage() == 2).toList();
        long failed = rest.stream().filter(d -> FAILURES.contains(d.status())).count();
        if (failed > 0 && (double) failed / rest.size() >= props.jobs().abortThreshold()) {
            abort(rollout, "failure_ratio");
        } else if (rest.stream().allMatch(RolloutStore.Deployment::finished)) {
            boolean healthy = rest.stream().noneMatch(d -> "aborted".equals(d.status()));
            finish(rollout, healthy ? "succeeded" : "failed", null);
        }
    }

    private void advanceCanary(RolloutStore.Rollout rollout, List<RolloutStore.Deployment> all) {
        RolloutStore.Deployment canary = all.stream().filter(d -> d.stage() == 1).findFirst().orElseThrow();
        if (!canary.finished()) {
            return;
        }
        if (!"active".equals(canary.status()) && !"superseded".equals(canary.status())) {
            abort(rollout, "expired".equals(canary.status()) ? "timeout" : "canary_failed");
            return;
        }
        List<UUID> rest = all.stream().filter(d -> d.stage() == 2).map(RolloutStore.Deployment::nodeId).toList();
        if (rest.isEmpty()) {
            finish(rollout, "succeeded", null);
            return;
        }
        String jobId = "tesis-spazia-" + rollout.rolloutId() + "-r";
        jobs.create(jobId, rollout.operation(), 2, releases.get(ReleaseKind.MODEL, rollout.modelVersionId()), rest);
        jdbc.sql("UPDATE model_rollout SET state = 'rolling', rest_job_id = ? WHERE rollout_id = ?")
                .params(jobId, rollout.rolloutId()).update();
        LOG.info("Canario sano; segunda etapa rollout_id={} job_id={}", rollout.rolloutId(), jobId);
    }

    /** Cancela los trabajos y deja {@code aborted} lo que no terminó: esos nodos conservan su versión. */
    void abort(RolloutStore.Rollout rollout, String reason) {
        List<RolloutStore.Deployment> pending = rollouts.deployments(rollout.rolloutId()).stream().filter(d -> !d.finished()).toList();
        // Solo se cancela un trabajo que sigue en curso: en la etapa del canario, el resto todavía no tiene trabajo.
        boolean rolling = "rolling".equals(rollout.state());
        if (pending.stream().anyMatch(d -> d.stage() == (rolling ? 2 : 1))) {
            gateway.cancel(rolling ? "tesis-spazia-" + rollout.rolloutId() + "-r" : rollout.canaryJobId());
        }
        pending.forEach(d -> transition(rollout, d, "aborted", null, null));
        finish(rollout, "aborted", reason);
        if (!"manual".equals(reason)) {
            audit.system("model_rollout.abort", "model_rollout", rollout.rolloutId(), rollout.spaceId(), Map.of("reason", reason,
                    "node_ids", pending.stream().map(d -> d.nodeId().toString()).toList()));
        }
    }

    private void finish(RolloutStore.Rollout rollout, String state, String reason) {
        jdbc.sql("UPDATE model_rollout SET state = :s, abort_reason = :r, finished_at = :at WHERE rollout_id = :id")
                .param("s", state).param("r", reason, java.sql.Types.VARCHAR).param("at", clock.instant().atOffset(ZoneOffset.UTC))
                .param("id", rollout.rolloutId()).update();
        meters.counter("spazia_model_rollouts_total", "state", state).increment();
        LOG.info("Despliegue terminado rollout_id={} estado={}", rollout.rolloutId(), state);
    }
}
