package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/** Acceso a {@code backup_drill} (CP-30, RNF-08): la tabla repite en CHECK las metas de RTO y RPO, así nada fuera de meta queda «passed». */
@Component
class BackupDrillStore {

    /** Ensayo de restauración; los campos sin medir son {@code null} (INV-03). */
    record Drill(UUID id, String sourceKind, Instant restorePoint, Instant startedAt, Instant finishedAt, Integer rtoSeconds,
                 Integer rpoSeconds, String outcome, String targetLabel, String evidenceRef, String notes) {

        Map<String, Object> view() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("backup_drill_id", id.toString());
            out.put("source_kind", sourceKind);
            out.put("restore_point", text(restorePoint));
            out.put("started_at", text(startedAt));
            out.put("finished_at", text(finishedAt));
            out.put("rto_seconds", rtoSeconds);
            out.put("rpo_seconds", rpoSeconds);
            out.put("outcome", outcome);
            out.put("target_label", targetLabel);
            out.put("evidence_ref", evidenceRef);
            out.put("notes", notes);
            return out;
        }

        private static String text(Instant i) {
            return i == null ? null : i.toString();
        }
    }

    private static final String COLUMNS = """
            backup_drill_id, source_kind, restore_point, started_at, finished_at, rto_seconds, rpo_seconds, outcome, target_label,
            evidence_ref, notes""";

    private final JdbcClient jdbc;

    BackupDrillStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Drill> latest() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM backup_drill ORDER BY started_at DESC, backup_drill_id DESC LIMIT 1")
                .query(BackupDrillStore::map).optional();
    }

    Optional<Drill> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM backup_drill WHERE backup_drill_id = ?").param(id).query(BackupDrillStore::map).optional();
    }

    /** Página por {@code (started_at, id)} descendente (OC-02); trae una fila de más para saber si hay siguiente. */
    List<Drill> page(Cursor after, int limit) {
        if (after == null) {
            return jdbc.sql("SELECT " + COLUMNS + " FROM backup_drill ORDER BY started_at DESC, backup_drill_id DESC LIMIT ?")
                    .param(limit + 1).query(BackupDrillStore::map).list();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM backup_drill WHERE (started_at, backup_drill_id) < (?, ?)"
                        + " ORDER BY started_at DESC, backup_drill_id DESC LIMIT ?")
                .param(utc(after.ts())).param(after.id()).param(limit + 1).query(BackupDrillStore::map).list();
    }

    void insert(Drill d) {
        jdbc.sql("INSERT INTO backup_drill (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(d.id(), d.sourceKind(), utc(d.restorePoint()), utc(d.startedAt()), utc(d.finishedAt()), d.rtoSeconds(),
                        d.rpoSeconds(), d.outcome(), d.targetLabel(), d.evidenceRef(), d.notes())
                .update();
    }

    /** Solo cierra o corrige un ensayo aún en curso; devuelve 0 si otro lo cerró antes (409). */
    int updateRunning(Drill d) {
        return jdbc.sql("""
                        UPDATE backup_drill SET source_kind = ?, restore_point = ?, started_at = ?, finished_at = ?, rto_seconds = ?,
                               rpo_seconds = ?, outcome = ?, target_label = ?, evidence_ref = ?, notes = ?
                        WHERE backup_drill_id = ? AND outcome = 'running'""")
                .params(d.sourceKind(), utc(d.restorePoint()), utc(d.startedAt()), utc(d.finishedAt()), d.rtoSeconds(), d.rpoSeconds(),
                        d.outcome(), d.targetLabel(), d.evidenceRef(), d.notes(), d.id())
                .update();
    }

    private static OffsetDateTime utc(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static Integer integer(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Drill map(ResultSet rs, int row) throws SQLException {
        return new Drill(rs.getObject("backup_drill_id", UUID.class), rs.getString("source_kind"), instant(rs, "restore_point"),
                instant(rs, "started_at"), instant(rs, "finished_at"), integer(rs, "rto_seconds"), integer(rs, "rpo_seconds"),
                rs.getString("outcome"), rs.getString("target_label"), rs.getString("evidence_ref"), rs.getString("notes"));
    }
}
