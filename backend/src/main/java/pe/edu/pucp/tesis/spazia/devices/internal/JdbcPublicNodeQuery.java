package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeQuery;

/** Alias visible del nodo sobre la tabla {@code node} (SPEC-022 R10), propia de este módulo. */
@Component
class JdbcPublicNodeQuery implements PublicNodeQuery {

    private final JdbcClient jdbc;

    JdbcPublicNodeQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> label(UUID nodeId) {
        return jdbc.sql("SELECT display_name FROM node WHERE node_id = ?").param(nodeId).query(String.class).optional()
                .filter(s -> !s.isBlank());
    }
}
