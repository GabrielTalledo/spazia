package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.ValidationNodes;

/** Consultas de {@code node}, {@code node_assignment}, {@code model_version} y {@code command} para la validación del conteo (FE-69). */
@Component
class JdbcValidationNodes implements ValidationNodes {

    private final JdbcClient jdbc;

    JdbcValidationNodes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isAssigned(UUID spaceId, UUID nodeId) {
        return jdbc.sql("SELECT count(*) > 0 FROM node_assignment WHERE node_id = ? AND space_id = ? AND valid @> now()")
                .param(nodeId).param(spaceId).query(Boolean.class).single();
    }

    @Override
    public Optional<UUID> modelVersionId(UUID nodeId) {
        return Optional.ofNullable(jdbc.sql("SELECT model_version_id FROM node WHERE node_id = ?").param(nodeId).query(UUID.class)
                .optional().orElse(null));
    }

    @Override
    public Optional<String> modelLabel(UUID modelVersionId) {
        return jdbc.sql("SELECT name || '@' || version FROM model_version WHERE model_version_id = ?").param(modelVersionId)
                .query(String.class).optional();
    }

    @Override
    public Set<UUID> endedWithoutResult(Collection<UUID> commandIds) {
        if (commandIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("SELECT command_id FROM command WHERE command_id IN (:ids) AND state IN ('expired', 'failed')")
                .param("ids", commandIds).query(UUID.class).list());
    }
}
