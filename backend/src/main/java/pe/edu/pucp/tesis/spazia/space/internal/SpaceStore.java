package pe.edu.pucp.tesis.spazia.space.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lectura y escritura de la tabla {@code space} (FE-80, FE-104; data-model §3.1) por clave primaria y por orden de alta. */
@Component
class SpaceStore {

    /** Fila completa del espacio; los JSON ya vienen leídos. */
    record Row(UUID spaceId, String name, String slug, String kind, int capacity, String timezone, JsonNode openingHours,
               String color, String description, JsonNode boundary, int boundaryVersion, double occupancyLow,
               double occupancyHigh, boolean publicData, String status, Instant createdAt) {
    }

    private static final String COLUMNS = """
            space_id, name, slug, kind, capacity, timezone, opening_hours::text, color, description, boundary_geojson::text,
            boundary_version, occupancy_low, occupancy_high, public_data_enabled, status, created_at
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    SpaceStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private Row map(ResultSet rs, int i) throws SQLException {
        String boundary = rs.getString(10);
        return new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getString(6),
                json.readTree(rs.getString(7)), rs.getString(8), rs.getString(9), boundary == null ? null : json.readTree(boundary),
                rs.getInt(11), rs.getDouble(12), rs.getDouble(13), rs.getBoolean(14), rs.getString(15),
                rs.getTimestamp(16).toInstant());
    }

    Optional<Row> find(UUID spaceId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space WHERE space_id = ?").param(spaceId).query(this::map).optional();
    }

    /** Página por orden de alta (OC-02): después del cursor, hasta {@code limit} filas. */
    List<Row> page(Cursor after, int limit) {
        if (after == null) {
            return jdbc.sql("SELECT " + COLUMNS + " FROM space ORDER BY created_at, space_id LIMIT ?").param(limit).query(this::map).list();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM space WHERE (created_at, space_id) > (?, ?) ORDER BY created_at, space_id LIMIT ?")
                .param(java.sql.Timestamp.from(after.ts())).param(after.id()).param(limit).query(this::map).list();
    }

    /** Cantidad de espacios; elige el color siguiente de la paleta (FE-98). */
    long count() {
        return jdbc.sql("SELECT count(*) FROM space").query(Long.class).single();
    }

    boolean nameTaken(String name, UUID except) {
        return jdbc.sql("SELECT count(*) FROM space WHERE lower(name) = lower(?) AND status <> 'archived' AND space_id <> ?")
                .param(name).param(except == null ? new UUID(0, 0) : except).query(Long.class).single() > 0;
    }

    void insert(Row r) {
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, timezone, opening_hours, color, description,
                                   boundary_geojson, boundary_version, public_data_enabled, status)
                VALUES (:id, :name, :slug, :kind, :cap, :tz, :hours::jsonb, :color, :desc, :geo::jsonb, :bv, :pub, :status)
                """)
                .param("id", r.spaceId()).param("name", r.name()).param("slug", r.slug()).param("kind", r.kind())
                .param("cap", r.capacity()).param("tz", r.timezone()).param("hours", r.openingHours().toString())
                .param("color", r.color()).param("desc", r.description())
                .param("geo", r.boundary() == null ? null : r.boundary().toString()).param("bv", r.boundaryVersion())
                .param("pub", r.publicData()).param("status", r.status()).update();
    }

    void update(Row r) {
        jdbc.sql("""
                UPDATE space SET name = :name, kind = :kind, capacity = :cap, timezone = :tz, opening_hours = :hours::jsonb,
                       description = :desc, public_data_enabled = :pub, status = :status, updated_at = now()
                WHERE space_id = :id
                """)
                .param("id", r.spaceId()).param("name", r.name()).param("kind", r.kind()).param("cap", r.capacity())
                .param("tz", r.timezone()).param("hours", r.openingHours().toString()).param("desc", r.description())
                .param("pub", r.publicData()).param("status", r.status()).update();
    }

    /** Guarda el polígono y sube la versión en 1 si la vigente es {@code expected}; falso si otra persona se adelantó (DLT-035). */
    boolean replaceBoundary(UUID spaceId, JsonNode geo, int expected) {
        return jdbc.sql("""
                UPDATE space SET boundary_geojson = :geo::jsonb, boundary_version = boundary_version + 1, updated_at = now()
                WHERE space_id = :id AND boundary_version = :expected
                """).param("geo", geo.toString()).param("id", spaceId).param("expected", expected).update() == 1;
    }

    /** Habilita las variables de la plantilla del tipo al crear el espacio (RNF-10): todas las del catálogo técnico. */
    void enableTemplateVariables(UUID spaceId) {
        jdbc.sql("INSERT INTO space_variable (space_id, variable_id, enabled) SELECT ?, variable_id, true FROM variable_catalog")
                .param(spaceId).update();
    }

    /** Habilita solo las variables del perfil de la plantilla (FE-81); las demás del catálogo quedan registradas y apagadas. */
    void enableVariables(UUID spaceId, Collection<String> codes) {
        jdbc.sql("""
                INSERT INTO space_variable (space_id, variable_id, enabled)
                SELECT :space, variable_id, code = ANY (CAST(:codes AS text[])) FROM variable_catalog
                """).param("space", spaceId).param("codes", codes.toArray(String[]::new)).update();
    }

    /** Guarda la plantilla de origen y la versión copiada (SPEC-030 R6); el espacio no vuelve a leerla. */
    void linkTemplate(UUID spaceId, UUID templateId, int version) {
        jdbc.sql("UPDATE space SET template_id = ?, template_version = ? WHERE space_id = ?").param(templateId).param(version)
                .param(spaceId).update();
    }
}
