package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lectura de <i>rollouts</i> y despliegues y sus vistas del contrato (ModelRollout, ModelDeployment). */
@Component
class RolloutStore {

    /** Estados finales de un despliegue (R13). */
    static final Set<String> FINISHED = Set.of("active", "failed", "rolled_back", "superseded", "rejected", "expired", "aborted");

    record Rollout(UUID rolloutId, UUID modelVersionId, String operation, UUID canaryNodeId, String state, String canaryJobId,
                   String restJobId, UUID requestedBy, UUID spaceId) {

        boolean open() {
            return "canary".equals(state) || "rolling".equals(state);
        }
    }

    record Deployment(UUID deploymentId, UUID rolloutId, UUID nodeId, UUID modelVersionId, String status, int stage,
                      Instant requestedAt) {

        boolean finished() {
            return FINISHED.contains(status);
        }
    }

    private final JdbcClient jdbc;

    RolloutStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Rollout> find(UUID rolloutId) {
        return read(rolloutId, "");
    }

    /** Bloquea el <i>rollout</i>; con {@code skipLocked} otra réplica que ya lo atiende hace que se omita. */
    Optional<Rollout> lock(UUID rolloutId, boolean skipLocked) {
        return read(rolloutId, skipLocked ? " FOR UPDATE SKIP LOCKED" : " FOR UPDATE");
    }

    private Optional<Rollout> read(UUID rolloutId, String lock) {
        return jdbc.sql("SELECT * FROM model_rollout WHERE rollout_id = ?" + lock).param(rolloutId)
                .query((rs, n) -> new Rollout(rolloutId, rs.getObject("model_version_id", UUID.class), rs.getString("operation"),
                        rs.getObject("canary_node_id", UUID.class), rs.getString("state"), rs.getString("canary_job_id"),
                        rs.getString("rest_job_id"), rs.getObject("requested_by", UUID.class), rs.getObject("space_id", UUID.class)))
                .optional();
    }

    List<UUID> open() {
        return jdbc.sql("SELECT rollout_id FROM model_rollout WHERE finished_at IS NULL ORDER BY created_at").query(UUID.class).list();
    }

    List<Deployment> deployments(UUID rolloutId) {
        return jdbc.sql("SELECT * FROM model_deployment WHERE rollout_id = ? ORDER BY stage, node_id").param(rolloutId)
                .query((rs, n) -> new Deployment(rs.getObject("model_deployment_id", UUID.class), rolloutId,
                        rs.getObject("node_id", UUID.class), rs.getObject("model_version_id", UUID.class), rs.getString("status"),
                        rs.getInt("stage"), rs.getTimestamp("requested_at").toInstant()))
                .list();
    }

    List<Map<String, Object>> views(UUID rolloutId) {
        return jdbc.sql("SELECT * FROM model_deployment WHERE rollout_id = ? ORDER BY stage, node_id").param(rolloutId)
                .query((rs, n) -> view(rs)).list();
    }

    /** Página por (solicitud, id) descendente; {@code userId} nulo = {@code admin}, si no, solo nodos de sus espacios. */
    List<Map<String, Object>> page(UUID userId, Instant beforeTs, UUID beforeId, int limit) {
        String sql = "SELECT d.* FROM model_deployment d WHERE true";
        Map<String, Object> params = new LinkedHashMap<>();
        if (userId != null) {
            sql += """
                     AND EXISTS (SELECT 1 FROM node_assignment a JOIN space_assignment s ON s.space_id = a.space_id
                       WHERE a.node_id = d.node_id AND a.valid @> now() AND s.app_user_id = :user)
                    """;
            params.put("user", userId);
        }
        if (beforeTs != null) {
            sql += " AND (d.requested_at, d.model_deployment_id) < (:ts, :id)";
            params.put("ts", beforeTs.atOffset(ZoneOffset.UTC));
            params.put("id", beforeId);
        }
        params.put("limit", limit);
        return jdbc.sql(sql + " ORDER BY d.requested_at DESC, d.model_deployment_id DESC LIMIT :limit").params(params)
                .query((rs, n) -> view(rs)).list();
    }

    Map<String, Object> rolloutView(UUID rolloutId) {
        return jdbc.sql("SELECT * FROM model_rollout WHERE rollout_id = ?").param(rolloutId).query((rs, n) -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("rollout_id", rolloutId);
            v.put("model_version_id", rs.getObject("model_version_id", UUID.class));
            v.put("operation", rs.getString("operation"));
            v.put("canary_node_id", rs.getObject("canary_node_id", UUID.class));
            v.put("state", rs.getString("state"));
            v.put("abort_reason", rs.getString("abort_reason"));
            v.put("created_at", ReleaseStore.text(rs.getTimestamp("created_at")));
            v.put("finished_at", ReleaseStore.text(rs.getTimestamp("finished_at")));
            v.put("deployments", views(rolloutId));
            return v;
        }).optional().orElseThrow(ModelError::notFound);
    }

    private static Map<String, Object> view(ResultSet rs) throws SQLException {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("model_deployment_id", rs.getObject("model_deployment_id", UUID.class));
        v.put("model_version_id", rs.getObject("model_version_id", UUID.class));
        v.put("node_id", rs.getObject("node_id", UUID.class));
        v.put("status", rs.getString("status"));
        v.put("stage", rs.getInt("stage"));
        v.put("requested_at", ReleaseStore.text(rs.getTimestamp("requested_at")));
        v.put("finished_at", ReleaseStore.text(rs.getTimestamp("finished_at")));
        v.put("detail", rs.getString("detail"));
        v.put("rollout_id", rs.getObject("rollout_id", UUID.class));
        v.put("operation", rs.getString("operation"));
        v.put("result_code", rs.getString("result_code"));
        return v;
    }
}
