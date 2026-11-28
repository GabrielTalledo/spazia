package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Filas de {@code report} (FE-73, F-05): cola de generación reclamada con {@code FOR UPDATE SKIP LOCKED} para que dos réplicas no
 * generen el mismo reporte, y un reporte por ejecución programada ({@code origin_kind = 'task'}, {@code origin_id = task_run_id}).
 */
@Component
public class ReportStore {

    public record Report(UUID id, UUID spaceId, String kind, LocalDate periodStart, LocalDate periodEnd, String format, List<String> sections,
                  String status, String objectKey, String originKind, UUID originId, Instant createdAt, Instant finishedAt) {
    }

    private static final String COLUMNS = "report_id, space_id, kind, period_start, period_end, format, sections, status, object_key, "
            + "origin_kind, origin_id, created_at, finished_at";

    private final JdbcClient jdbc;

    ReportStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Report r) {
        jdbc.sql("""
                INSERT INTO report (report_id, space_id, kind, period_start, period_end, format, sections, status, origin_kind, origin_id,
                                    created_at)
                VALUES (:id, :s, :k, :ps, :pe, :f, :sec, :st, :ok, :oid, :at)
                """).param("id", r.id()).param("s", r.spaceId()).param("k", r.kind()).param("ps", r.periodStart())
                .param("pe", r.periodEnd()).param("f", r.format()).param("sec", r.sections().toArray(String[]::new))
                .param("st", r.status()).param("ok", r.originKind()).param("oid", r.originId()).param("at", utc(r.createdAt())).update();
    }

    /** Inserta el reporte de una ejecución programada; falso si otra réplica ya lo creó (índice único parcial, SR-03). */
    boolean insertForTask(Report r) {
        return jdbc.sql("""
                INSERT INTO report (report_id, space_id, kind, period_start, period_end, format, sections, status, origin_kind, origin_id,
                                    created_at, claimed_at)
                VALUES (:id, :s, :k, :ps, :pe, :f, :sec, :st, 'task', :oid, :at, :at)
                ON CONFLICT (origin_id) WHERE origin_kind = 'task' DO NOTHING
                """).param("id", r.id()).param("s", r.spaceId()).param("k", r.kind()).param("ps", r.periodStart())
                .param("pe", r.periodEnd()).param("f", r.format()).param("sec", r.sections().toArray(String[]::new))
                .param("st", r.status()).param("oid", r.originId()).param("at", utc(r.createdAt())).update() == 1;
    }

    /** Reportes a pedido en curso desde antes de {@code staleBefore}: la réplica cayó; pasan a fallidos para pedirlos de nuevo (SR-04). */
    int failStaleRunning(Instant staleBefore, Instant now) {
        return jdbc.sql("""
                UPDATE report SET status = 'failed', finished_at = :now
                 WHERE status = 'running' AND origin_kind = 'user' AND claimed_at < :before
                """).param("now", utc(now)).param("before", utc(staleBefore)).update();
    }

    public Optional<Report> find(UUID spaceId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM report WHERE report_id = :id AND space_id = :s").param("id", id).param("s", spaceId)
                .query(ReportStore::map).optional();
    }

    /** Estado del resumen de cada reporte dado; los reportes sin resumen no aparecen (ReportSummary, FE-115). */
    java.util.Map<UUID, String> summaryStatuses(List<UUID> reportIds) {
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        if (!reportIds.isEmpty()) {
            jdbc.sql("SELECT report_id, status FROM report_summary WHERE report_id IN (:ids)").param("ids", reportIds)
                    .query(rs -> {
                        out.put(rs.getObject(1, UUID.class), rs.getString(2));
                    });
        }
        return out;
    }

    Optional<Report> byTaskRun(UUID taskRunId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM report WHERE origin_kind = 'task' AND origin_id = :r").param("r", taskRunId)
                .query(ReportStore::map).optional();
    }

    /** Página por {@code (created_at, report_id)} descendente (ix_report_space). */
    List<Report> page(UUID spaceId, Instant beforeTs, UUID beforeId, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM report
                        WHERE space_id = :s
                          AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, report_id) < (CAST(:ts AS timestamptz), :bid))
                        ORDER BY created_at DESC, report_id DESC
                        LIMIT :n
                        """).param("s", spaceId).param("ts", utc(beforeTs)).param("bid", beforeId).param("n", limit)
                .query(ReportStore::map).list();
    }

    /** Reclama el reporte en cola más antiguo y lo marca en curso; vacío si no hay o si otra réplica los tiene. */
    Optional<Report> claimQueued() {
        Optional<UUID> id = jdbc.sql("""
                SELECT report_id FROM report
                 WHERE status = 'queued'
                 ORDER BY created_at
                 LIMIT 1
                 FOR UPDATE SKIP LOCKED
                """).query(UUID.class).optional();
        id.ifPresent(r -> jdbc.sql("UPDATE report SET status = 'running', claimed_at = now() WHERE report_id = :id").param("id", r).update());
        return id.flatMap(r -> jdbc.sql("SELECT " + COLUMNS + " FROM report WHERE report_id = :id").param("id", r)
                .query(ReportStore::map).optional());
    }

    void status(UUID id, String status) {
        jdbc.sql("UPDATE report SET status = :st WHERE report_id = :id").param("st", status).param("id", id).update();
    }

    /** Marca listo solo una vez; falso si otra réplica ya lo dejó listo (así el aviso sale una sola vez). */
    boolean ready(UUID id, String objectKey, Instant now) {
        return jdbc.sql("UPDATE report SET status = 'ready', object_key = :k, finished_at = :now WHERE report_id = :id AND status <> 'ready'")
                .param("k", objectKey).param("now", utc(now)).param("id", id).update() == 1;
    }

    void failed(UUID id, Instant now) {
        jdbc.sql("UPDATE report SET status = 'failed', finished_at = :now WHERE report_id = :id").param("now", utc(now))
                .param("id", id).update();
    }

    private static Report map(ResultSet rs, int n) throws SQLException {
        String[] sections = (String[]) rs.getArray("sections").getArray();
        return new Report(rs.getObject("report_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getString("kind"),
                rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class), rs.getString("format"),
                Arrays.asList(sections), rs.getString("status"), rs.getString("object_key"), rs.getString("origin_kind"),
                rs.getObject("origin_id", UUID.class), instant(rs, "created_at"), instant(rs, "finished_at"));
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    static OffsetDateTime utc(Instant i) {
        return i == null ? null : i.atOffset(ZoneOffset.UTC);
    }
}
