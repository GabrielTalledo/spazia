package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/**
 * Inicio y aborto de despliegues escalonados (FE-65, SPEC-023 R6, R11, R14, R17): el primer trabajo va solo al nodo canario; los demás
 * esperan a que {@link RolloutProgress} lo confirme sano.
 */
@Service
class RolloutService {

    private static final Logger LOG = LoggerFactory.getLogger(RolloutService.class);

    private final JdbcClient jdbc;
    private final RolloutStore rollouts;
    private final ReleaseStore releases;
    private final RolloutJobs jobs;
    private final RolloutProgress progress;
    private final AuditTrail audit;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    RolloutService(JdbcClient jdbc, RolloutStore rollouts, ReleaseStore releases, RolloutJobs jobs, RolloutProgress progress,
                   AuditTrail audit, Clock clock) {
        this.jdbc = jdbc;
        this.rollouts = rollouts;
        this.releases = releases;
        this.jobs = jobs;
        this.progress = progress;
        this.audit = audit;
        this.clock = clock;
    }

    record Request(UUID modelVersionId, List<UUID> nodeIds, String operation, UUID canary) {

        static Request parse(JsonNode body) {
            try {
                Set<UUID> nodes = new LinkedHashSet<>();
                body.path("node_ids").forEach(n -> nodes.add(UUID.fromString(n.asString())));
                String operation = body.path("operation").asString("deploy_model");
                if (nodes.isEmpty() || !Set.of("deploy_model", "rollback_model").contains(operation)) {
                    throw ModelError.invalid("node_ids", "Indica los nodos y una operación válida.");
                }
                List<UUID> ordered = new ArrayList<>(nodes);
                UUID canary = body.hasNonNull("canary_node_id") ? UUID.fromString(body.get("canary_node_id").asString()) : ordered.get(0);
                if (!nodes.contains(canary)) {
                    throw ModelError.invalid("canary_node_id", "El nodo de prueba debe estar entre los elegidos.");
                }
                return new Request(UUID.fromString(body.path("model_version_id").asString("")), ordered, operation, canary);
            } catch (IllegalArgumentException e) {
                throw ModelError.invalid("model_version_id", "Algún valor no es válido.");
            }
        }
    }

    /** Crea el <i>rollout</i>; con {@code spaceId} todos los nodos deben estar asignados a ese espacio (R14). */
    @Transactional
    List<Map<String, Object>> start(Request request, UUID spaceId, Actor actor) {
        ReleaseStore.Release release = releases.lock(ReleaseKind.MODEL, request.modelVersionId());
        if (!"approved".equals(release.status()) || release.signature() == null) {
            throw ModelError.conflict("model_version_id", "Solo se despliega una versión aprobada y firmada.");
        }
        requireNodes(request.nodeIds(), spaceId);
        UUID rolloutId = newId();
        String canaryJob = "tesis-spazia-" + rolloutId + "-c";
        jdbc.sql("""
                INSERT INTO model_rollout (rollout_id, model_version_id, operation, canary_node_id, canary_job_id, requested_by,
                    space_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """).params(rolloutId, request.modelVersionId(), request.operation(), request.canary(), canaryJob, actor.userId(),
                spaceId, clock.instant().atOffset(ZoneOffset.UTC)).update();
        for (UUID node : request.nodeIds()) {
            insertDeployment(rolloutId, request, node, node.equals(request.canary()) ? 1 : 2);
        }
        audit.user("model_rollout." + (request.operation().equals("rollback_model") ? "rollback" : "deploy"), "model_rollout",
                rolloutId, spaceId, actor.userId(), Map.of("version", release.version(),
                        "node_ids", request.nodeIds().stream().map(UUID::toString).toList()));
        // Al final: si el trabajo no se puede crear, la transacción no deja un rollout sin trabajo.
        jobs.create(canaryJob, request.operation(), 1, release, List.of(request.canary()));
        LOG.info("Despliegue iniciado rollout_id={} job_id={}", rolloutId, canaryJob);
        return rollouts.views(rolloutId);
    }

    /** Aborto manual: 409 si ya terminó. */
    @Transactional
    Map<String, Object> abort(UUID rolloutId, Actor actor) {
        RolloutStore.Rollout rollout = rollouts.lock(rolloutId, false).orElseThrow(ModelError::notFound);
        if (!rollout.open()) {
            throw ModelError.conflict("rollout_id", "El despliegue ya terminó.");
        }
        progress.abort(rollout, "manual");
        audit.user("model_rollout.abort", "model_rollout", rolloutId, rollout.spaceId(), actor.userId(),
                Map.of("version", releases.get(ReleaseKind.MODEL, rollout.modelVersionId()).version(), "node_ids",
                        rollouts.deployments(rolloutId).stream().map(d -> d.nodeId().toString()).toList()));
        return rollouts.rolloutView(rolloutId);
    }

    /** Nodos de un <i>rollout</i>, para decidir quién puede verlo o abortarlo. */
    List<Optional<UUID>> spacesOf(UUID rolloutId) {
        return rollouts.deployments(rolloutId).stream().map(d -> progress.spaceOf(d.nodeId())).toList();
    }

    private void requireNodes(List<UUID> nodes, UUID spaceId) {
        for (UUID node : nodes) {
            Optional<String> status = jdbc.sql("SELECT status FROM node WHERE node_id = ? FOR UPDATE").param(node)
                    .query(String.class).optional();
            boolean outside = spaceId != null && !progress.spaceOf(node).map(spaceId::equals).orElse(false);
            if (status.isEmpty() || "retired".equals(status.get()) || outside) {
                throw ModelError.notFound();
            }
            boolean busy = jdbc.sql("""
                    SELECT EXISTS (SELECT 1 FROM model_deployment d JOIN model_rollout r ON r.rollout_id = d.rollout_id
                        WHERE d.node_id = ? AND r.finished_at IS NULL)
                    """).param(node).query(Boolean.class).single();
            if (busy) {
                throw ModelError.conflict("node_ids", "Un nodo ya tiene un despliegue en curso.");
            }
        }
    }

    private void insertDeployment(UUID rolloutId, Request request, UUID node, int stage) {
        jdbc.sql("""
                INSERT INTO model_deployment (model_deployment_id, model_version_id, node_id, status, stage, requested_at, rollout_id,
                    operation)
                VALUES (?, ?, ?, 'pending', ?, ?, ?, ?)
                """).params(newId(), request.modelVersionId(), node, stage, clock.instant().atOffset(ZoneOffset.UTC), rolloutId,
                request.operation()).update();
    }

    private UUID newId() {
        return new UUID((clock.millis() << 16) | 0x7000L | random.nextInt(0x1000), 0x8000000000000000L | (random.nextLong() >>> 2));
    }
}
