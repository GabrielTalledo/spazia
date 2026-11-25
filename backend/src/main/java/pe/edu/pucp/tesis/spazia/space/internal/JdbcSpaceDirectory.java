package pe.edu.pucp.tesis.spazia.space.internal;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/** Lee {@code space_variable}, {@code variable_catalog}, {@code space} y {@code zone} por la clave primaria (D-11, R17). */
@Component
class JdbcSpaceDirectory implements SpaceDirectory {

    private final JdbcClient jdbc;

    JdbcSpaceDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, EnabledVariable> enabledVariables(UUID spaceId) {
        Map<String, EnabledVariable> result = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT c.variable_id, c.code, c.valid_min, c.valid_max
                        FROM space_variable v JOIN variable_catalog c ON c.variable_id = v.variable_id
                        WHERE v.space_id = ? AND v.enabled
                        """)
                .param(spaceId)
                .query((rs, i) -> new EnabledVariable(rs.getShort(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4)))
                .list()
                .forEach(v -> result.put(v.code(), v));
        return result;
    }

    @Override
    public ZoneId timezone(UUID spaceId) {
        return jdbc.sql("SELECT timezone FROM space WHERE space_id = ?").param(spaceId)
                .query(String.class).optional().map(ZoneId::of).orElse(ZoneId.of("America/Lima"));
    }

    @Override
    public boolean zoneBelongs(UUID spaceId, UUID zoneId) {
        return jdbc.sql("SELECT count(*) FROM zone WHERE space_id = ? AND zone_id = ?").param(spaceId).param(zoneId)
                .query(Long.class).single() > 0;
    }
}
