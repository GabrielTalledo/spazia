package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.ModelDeployments;

/** Versión de modelo activa por nodo y por espacio para otros módulos (puerto {@link ModelDeployments}, SPEC-023 §2.1 F). */
@Component
class ActiveModelDeployments implements ModelDeployments {

    private static final String SELECT = """
            SELECT d.node_id, d.model_version_id, m.name, m.version, coalesce(d.finished_at, d.requested_at) AS activated_at
            FROM model_deployment d JOIN model_version m ON m.model_version_id = d.model_version_id
            """;

    private final JdbcClient jdbc;

    ActiveModelDeployments(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ActiveModel> activeModel(UUID nodeId) {
        return jdbc.sql(SELECT + " WHERE d.status = 'active' AND d.node_id = ?").param(nodeId).query((rs, n) -> map(rs)).optional();
    }

    @Override
    public List<ActiveModel> activeModelsInSpace(UUID spaceId) {
        return jdbc.sql(SELECT + """
                 JOIN node_assignment a ON a.node_id = d.node_id AND a.valid @> now()
                 WHERE d.status = 'active' AND a.space_id = ? ORDER BY d.node_id
                """).param(spaceId).query((rs, n) -> map(rs)).list();
    }

    private static ActiveModel map(ResultSet rs) throws SQLException {
        return new ActiveModel(rs.getObject("node_id", UUID.class), rs.getObject("model_version_id", UUID.class), rs.getString("name"),
                rs.getString("version"), rs.getTimestamp("activated_at").toInstant());
    }
}
