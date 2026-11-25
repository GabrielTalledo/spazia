package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.ModelCatalog;

/** Busca el modelo por {@code uq_model_version (name, version)}. */
@Component
class JdbcModelCatalog implements ModelCatalog {

    private final JdbcClient jdbc;

    JdbcModelCatalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> modelVersionId(String nameAtVersion) {
        if (nameAtVersion == null || nameAtVersion.indexOf('@') < 1) {
            return Optional.empty();
        }
        int at = nameAtVersion.indexOf('@');
        return jdbc.sql("SELECT model_version_id FROM model_version WHERE name = ? AND version = ?")
                .param(nameAtVersion.substring(0, at)).param(nameAtVersion.substring(at + 1))
                .query(UUID.class).optional();
    }
}
