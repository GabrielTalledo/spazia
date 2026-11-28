package pe.edu.pucp.tesis.spazia.space.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.ZoneCatalog;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Conjuntos versionados de zonas (FE-66, ADR-0024 P1, SPEC-024 §2.1 E): cada publicación crea filas nuevas con
 * {@code zone_set_version = N} y solo cambia {@code active} de las anteriores, para que los conteos pasados conserven su geometría.
 * Toda consulta lleva {@code space_id} (SD-07); {@code ix_zone_set} sirve a la versión vigente y al historial.
 */
@Component
class JdbcZoneCatalog implements ZoneCatalog {

    /** Zona por publicar: nombre único en el conjunto, vértices {@code [x, y]} y si queda activa. */
    record Draft(String name, JsonNode polygonPx, boolean active) {
    }

    /** Fila guardada de una zona, con su versión de conjunto y su fecha. */
    record Row(UUID zoneId, String name, int version, int setVersion, JsonNode polygonPx, boolean active, Instant createdAt,
               UUID createdBy) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    JdbcZoneCatalog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<Integer> currentZonesVersion(UUID spaceId) {
        return jdbc.sql("SELECT zone_set_version FROM zone WHERE space_id = ? ORDER BY zone_set_version DESC LIMIT 1").param(spaceId)
                .query(Integer.class).optional();
    }

    @Override
    public List<ZoneView> zones(UUID spaceId, int version) {
        return rows(spaceId, version, version).stream().map(r -> new ZoneView(r.zoneId(), r.name(), r.version(), pairs(r.polygonPx()),
                r.active())).toList();
    }

    /** Zonas activas vigentes del espacio. */
    List<Row> active(UUID spaceId) {
        return jdbc.sql(SELECT + " WHERE space_id = ? AND active ORDER BY name, version").param(spaceId).query(this::row).list();
    }

    /**
     * Publica la versión siguiente del conjunto bajo un candado por espacio: desactiva las zonas vigentes e inserta una fila por zona,
     * cuya versión por nombre es la anterior + 1 ({@code uq_zone_version}). Devuelve el número de versión del conjunto.
     */
    int publish(UUID spaceId, List<Draft> drafts, int imageWidthPx, UUID createdBy) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param("zone-set/" + spaceId).query().listOfRows();
        int next = jdbc.sql("SELECT COALESCE(max(zone_set_version), 0) + 1 FROM zone WHERE space_id = ?").param(spaceId)
                .query(Integer.class).single();
        jdbc.sql("UPDATE zone SET active = false WHERE space_id = ? AND active").param(spaceId).update();
        for (Draft d : drafts) {
            int version = jdbc.sql("SELECT COALESCE(max(version), 0) + 1 FROM zone WHERE space_id = ? AND name = ?")
                    .param(spaceId).param(d.name()).query(Integer.class).single();
            jdbc.sql("""
                    INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active, created_by, image_width_px, zone_set_version)
                    VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
                    """).param(UUID.randomUUID()).param(spaceId).param(d.name()).param(version).param(d.polygonPx().toString())
                    .param(d.active()).param(createdBy).param((short) imageWidthPx).param(next).update();
        }
        return next;
    }

    /** Filas de las versiones de conjunto entre {@code from} y {@code to}, de la más nueva a la más antigua. */
    List<Row> rows(UUID spaceId, int from, int to) {
        return jdbc.sql(SELECT + " WHERE space_id = ? AND zone_set_version BETWEEN ? AND ? ORDER BY zone_set_version DESC, name")
                .param(spaceId).param(from).param(to).query(this::row).list();
    }

    /** Números de versión del conjunto menores que {@code before}, del más nuevo al más antiguo. */
    List<Integer> versions(UUID spaceId, int before, int limit) {
        return jdbc.sql("""
                SELECT DISTINCT zone_set_version FROM zone WHERE space_id = ? AND zone_set_version < ?
                ORDER BY zone_set_version DESC LIMIT ?
                """).param(spaceId).param(before).param(limit).query(Integer.class).list();
    }

    /** Agrupa las filas por versión de conjunto, conservando el orden. */
    static Map<Integer, List<Row>> bySet(List<Row> rows) {
        Map<Integer, List<Row>> out = new LinkedHashMap<>();
        rows.forEach(r -> out.computeIfAbsent(r.setVersion(), k -> new ArrayList<>()).add(r));
        return out;
    }

    private static final String SELECT = """
            SELECT zone_id, name, version, zone_set_version, polygon_px::text AS polygon, active, created_at, created_by FROM zone""";

    private Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getObject("zone_id", UUID.class), rs.getString("name"), rs.getInt("version"), rs.getInt("zone_set_version"),
                json.readTree(rs.getString("polygon")), rs.getBoolean("active"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getObject("created_by", UUID.class));
    }

    private static List<int[]> pairs(JsonNode polygon) {
        List<int[]> out = new ArrayList<>();
        for (JsonNode p : polygon) {
            if (p.isArray() && p.size() == 2) {
                out.add(new int[] {p.get(0).asInt(), p.get(1).asInt()});
            }
        }
        return out;
    }
}
