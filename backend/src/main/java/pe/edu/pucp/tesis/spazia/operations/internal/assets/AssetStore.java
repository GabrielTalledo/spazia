package pe.edu.pucp.tesis.spazia.operations.internal.assets;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Tabla {@code asset} y sus tareas (SPEC-030 §2.4, FE-26): toda consulta lleva {@code space_id}, así un activo de otro espacio no se lee
 * ni se modifica por error (INV-05). El nombre único por espacio lo garantiza {@code uq_asset_space_name}.
 */
@Component
class AssetStore {

    /** Fila del activo. */
    record Row(UUID assetId, UUID spaceId, String name, String kind, String serial, LocalDate installedOn, String locationNote,
               String status, Instant createdAt, Instant updatedAt) {

        Map<String, Object> view() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("asset_id", assetId);
            m.put("space_id", spaceId);
            m.put("name", name);
            m.put("kind", kind);
            m.put("serial", serial);
            m.put("installed_on", installedOn == null ? null : installedOn.toString());
            m.put("location_note", locationNote);
            m.put("status", status);
            m.put("created_at", createdAt.toString());
            m.put("updated_at", updatedAt.toString());
            return m;
        }
    }

    /** Tarea enlazada para la ficha del activo (WorkItemLink). */
    record Link(UUID workItemId, String title, String status, Instant closedAt) {
    }

    private static final String COLUMNS = """
            asset_id, space_id, name, kind, serial, installed_on, location_note, status, created_at, updated_at""";

    private final JdbcClient jdbc;

    AssetStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Row map(ResultSet rs, int i) throws SQLException {
        Date installed = rs.getDate(6);
        return new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                installed == null ? null : installed.toLocalDate(), rs.getString(7), rs.getString(8), rs.getTimestamp(9).toInstant(),
                rs.getTimestamp(10).toInstant());
    }

    Optional<Row> find(UUID spaceId, UUID assetId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM asset WHERE space_id = ? AND asset_id = ?").param(spaceId).param(assetId)
                .query(AssetStore::map).optional();
    }

    /** Página por orden de alta; {@code status} y {@code kind} nulos no filtran. */
    List<Row> page(UUID spaceId, String status, String kind, Cursor after, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM asset WHERE space_id = :space AND (CAST(:status AS text) IS NULL OR status = :status)
                          AND (CAST(:kind AS text) IS NULL OR kind = :kind)
                          AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, asset_id) > (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                        ORDER BY created_at, asset_id LIMIT :limit""")
                .param("space", spaceId).param("status", status).param("kind", kind)
                .param("ts", after == null ? null : Timestamp.from(after.ts())).param("id", after == null ? null : after.id())
                .param("limit", limit).query(AssetStore::map).list();
    }

    /** Activos no retirados del espacio, por nombre (para elegir en una tarea). */
    List<Row> active(UUID spaceId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM asset WHERE space_id = ? AND status <> 'retired' ORDER BY lower(name)")
                .param(spaceId).query(AssetStore::map).list();
    }

    void insert(Row r, UUID createdBy) {
        jdbc.sql("""
                INSERT INTO asset (asset_id, space_id, name, kind, serial, installed_on, location_note, status, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .param(r.assetId()).param(r.spaceId()).param(r.name()).param(r.kind()).param(r.serial())
                .param(r.installedOn() == null ? null : Date.valueOf(r.installedOn())).param(r.locationNote()).param(r.status())
                .param(createdBy).update();
    }

    void update(Row r) {
        jdbc.sql("""
                UPDATE asset SET name = ?, kind = ?, serial = ?, installed_on = ?, location_note = ?, status = ?, updated_at = now()
                WHERE space_id = ? AND asset_id = ?""")
                .param(r.name()).param(r.kind()).param(r.serial()).param(r.installedOn() == null ? null : Date.valueOf(r.installedOn()))
                .param(r.locationNote()).param(r.status()).param(r.spaceId()).param(r.assetId()).update();
    }

    /** Tareas del activo, de la más reciente a la más antigua (A13); hasta 100, como el contrato. */
    List<Link> workItems(UUID spaceId, UUID assetId) {
        return jdbc.sql("""
                        SELECT work_item_id, title, status, closed_at FROM work_item WHERE space_id = ? AND asset_id = ?
                        ORDER BY created_at DESC, work_item_id DESC LIMIT 100""")
                .param(spaceId).param(assetId)
                .query((rs, i) -> new Link(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant()))
                .list();
    }
}
