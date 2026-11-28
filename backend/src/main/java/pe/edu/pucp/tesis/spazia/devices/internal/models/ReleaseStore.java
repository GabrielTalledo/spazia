package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Lectura de versiones de modelo y del agente y su vista del contrato (ModelVersion, AgentRelease). */
@Component
class ReleaseStore {

    record Release(UUID id, ReleaseKind kind, String name, String version, String artifactKey, long sizeBytes, String sha256,
                   String status, String artifactStatus, byte[] manifest, byte[] signature, boolean hasMetrics) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ReleaseStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Fila bloqueada hasta el fin de la transacción en curso; 404 si no existe. */
    Release lock(ReleaseKind kind, UUID id) {
        return read(kind, id, " FOR UPDATE").orElseThrow(ModelError::notFound);
    }

    Release get(ReleaseKind kind, UUID id) {
        return read(kind, id, "").orElseThrow(ModelError::notFound);
    }

    private Optional<Release> read(ReleaseKind kind, UUID id, String lock) {
        return jdbc.sql("SELECT * FROM " + kind.table + " WHERE " + kind.idColumn + " = ?" + lock).param(id)
                .query((rs, n) -> new Release(id, kind, kind == ReleaseKind.MODEL ? rs.getString("name") : ReleaseBody.AGENT_NAME,
                        rs.getString("version"), rs.getString("artifact_key"), rs.getLong("size_bytes"), rs.getString("sha256"),
                        rs.getString("status"), rs.getString("artifact_status"), rs.getBytes("manifest"), rs.getBytes("signature"),
                        kind == ReleaseKind.MODEL && rs.getString("metrics") != null))
                .optional();
    }

    List<Map<String, Object>> list(ReleaseKind kind) {
        return jdbc.sql(select(kind) + " ORDER BY t.created_at DESC").query((rs, n) -> view(kind, rs)).list();
    }

    Map<String, Object> view(ReleaseKind kind, UUID id) {
        return jdbc.sql(select(kind) + " WHERE t." + kind.idColumn + " = ?").param(id).query((rs, n) -> view(kind, rs)).optional()
                .orElseThrow(ModelError::notFound);
    }

    private static String select(ReleaseKind kind) {
        String nodes = kind == ReleaseKind.MODEL
                ? ", (SELECT count(*) FROM model_deployment d WHERE d.model_version_id = t.model_version_id AND d.status = 'active') AS nodes"
                : "";
        return "SELECT t.*" + nodes + " FROM " + kind.table + " t";
    }

    private Map<String, Object> view(ReleaseKind kind, ResultSet rs) throws SQLException {
        boolean model = kind == ReleaseKind.MODEL;
        Map<String, Object> v = new LinkedHashMap<>();
        v.put(kind.idColumn, rs.getObject(kind.idColumn, UUID.class));
        if (model) {
            v.put("name", rs.getString("name"));
        }
        v.put("version", rs.getString("version"));
        v.put("sha256", rs.getString("sha256"));
        v.put("status", rs.getString("status"));
        // Las filas anteriores a F4 no tienen tamaño ni versión mínima: se omiten en lugar de inventarlos.
        putIfPresent(v, "size_bytes", rs.getObject("size_bytes"));
        putIfPresent(v, "min_agent_version", rs.getString("min_agent_version"));
        v.put("counter", rs.getInt("counter"));
        v.put("artifact_status", rs.getString("artifact_status"));
        v.put("signature_status", rs.getBytes("signature") == null ? "missing" : "valid");
        v.put("approved_at", text(rs.getTimestamp("approved_at")));
        v.put("created_at", text(rs.getTimestamp("created_at")));
        if (model) {
            String metrics = rs.getString("metrics");
            v.put("format", rs.getString("format"));
            v.put("input_size", rs.getInt("input_size"));
            putIfPresent(v, "source_weights_sha256", rs.getString("source_weights_sha256"));
            v.put("metrics", metrics == null ? null : json.readTree(metrics));
            v.put("retired_at", text(rs.getTimestamp("retired_at")));
            v.put("active_nodes", rs.getInt("nodes"));
        }
        return v;
    }

    List<UUID> activeNodes(UUID modelVersionId) {
        return new ArrayList<>(jdbc.sql("""
                SELECT node_id FROM model_deployment WHERE model_version_id = :m AND status = 'active'
                UNION SELECT node_id FROM node WHERE model_version_id = :m AND status <> 'retired'
                """).param("m", modelVersionId).query(UUID.class).list());
    }

    private static void putIfPresent(Map<String, Object> view, String key, Object value) {
        if (value != null) {
            view.put(key, value);
        }
    }

    static String text(Timestamp ts) {
        Instant at = ts == null ? null : ts.toInstant();
        return at == null ? null : at.toString();
    }
}
