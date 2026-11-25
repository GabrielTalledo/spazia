package pe.edu.pucp.tesis.spazia.space.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Catálogo de variables por espacio (FE-82, data-model §3.1): lista el catálogo con lo habilitado en el espacio y guarda la
 * habilitación y los umbrales de una variable con {@code ON CONFLICT} sobre la clave primaria.
 */
@Component
class SpaceVariableStore {

    /** Fila del catálogo vista desde un espacio; {@code thresholds} es {@code {}} si hereda del catálogo. */
    record Row(short variableId, String code, String unit, boolean enabled, int precision, JsonNode thresholds,
               JsonNode categories, double validMin, double validMax) {
    }

    private static final String SELECT = """
            SELECT c.variable_id, c.code, c.unit, COALESCE(v.enabled, false), c.precision,
                   COALESCE(v.thresholds, '{}'::jsonb)::text, c.categories::text, c.valid_min, c.valid_max
            FROM variable_catalog c
            LEFT JOIN space_variable v ON v.variable_id = c.variable_id AND v.space_id = :space
            """;

    private final JdbcClient jdbc;
    private final JsonMapper mapper;

    SpaceVariableStore(JdbcClient jdbc, JsonMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    boolean spaceExists(UUID spaceId) {
        return jdbc.sql("SELECT count(*) FROM space WHERE space_id = ?").param(spaceId).query(Long.class).single() > 0;
    }

    List<Row> list(UUID spaceId) {
        return jdbc.sql(SELECT + " ORDER BY c.variable_id").param("space", spaceId).query(this::row).list();
    }

    Optional<Row> find(UUID spaceId, String code) {
        return jdbc.sql(SELECT + " WHERE c.code = :code").param("space", spaceId).param("code", code).query(this::row).optional();
    }

    void save(UUID spaceId, short variableId, boolean enabled, JsonNode thresholds) {
        jdbc.sql("""
                        INSERT INTO space_variable (space_id, variable_id, enabled, thresholds)
                        VALUES (:space, :variable, :enabled, :thresholds::jsonb)
                        ON CONFLICT (space_id, variable_id) DO UPDATE SET enabled = excluded.enabled, thresholds = excluded.thresholds
                        """)
                .param("space", spaceId).param("variable", variableId).param("enabled", enabled)
                .param("thresholds", mapper.writeValueAsString(thresholds)).update();
    }

    private Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getShort(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getInt(5),
                mapper.readTree(rs.getString(6)), mapper.readTree(rs.getString(7)), rs.getDouble(8), rs.getDouble(9));
    }
}
