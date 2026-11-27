package pe.edu.pucp.tesis.spazia.scheduling.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Acceso a {@code scheduled_task} (data-model §3.8, SD-09): alta, cambio, consulta paginada por espacio o global. */
@Component
class TaskStore {

    /** Tarea programada tal como se guarda; exactamente uno de {@code cronExpr} y {@code runAt} (ck_scheduled_task_when). */
    record Task(UUID id, String scope, UUID spaceId, String kind, String cronExpr, Instant runAt, String title, String timezone,
                Map<String, Object> params, boolean enabled, Instant nextRunAt, Instant lastRunAt, UUID createdBy, Instant createdAt) {
    }

    static final String COLUMNS = """
            scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params::text, enabled, next_run_at,
            last_run_at, created_by, created_at""";

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    TaskStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    static OffsetDateTime utc(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    static Instant instant(ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    Task map(ResultSet rs) throws SQLException {
        return new Task(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5),
                instant(rs, 6), rs.getString(7), rs.getString(8), json.readValue(rs.getString(9), MAP), rs.getBoolean(10),
                instant(rs, 11), instant(rs, 12), rs.getObject(13, UUID.class), instant(rs, 14));
    }

    Optional<Task> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scheduled_task WHERE scheduled_task_id = :id").param("id", id)
                .query((rs, n) -> map(rs)).optional();
    }

    /** Página por {@code (created_at, id)} descendente; {@code spaceId} nulo lista todas (solo admin). */
    List<Task> page(UUID spaceId, Instant beforeTs, UUID beforeId, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM scheduled_task
                        WHERE (CAST(:s AS uuid) IS NULL OR space_id = :s)
                          AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, scheduled_task_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                        ORDER BY created_at DESC, scheduled_task_id DESC
                        LIMIT :n""")
                .param("s", spaceId).param("ts", utc(beforeTs)).param("id", beforeId).param("n", limit)
                .query((rs, n) -> map(rs)).list();
    }

    void insert(Task t) {
        jdbc.sql("""
                INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, run_at, title, timezone, params, enabled,
                                            next_run_at, created_by)
                VALUES (:id, :scope, :s, :kind, :cron, :runAt, :title, :tz, CAST(:params AS jsonb), :enabled, :next, :by)
                """).param("id", t.id()).param("scope", t.scope()).param("s", t.spaceId()).param("kind", t.kind())
                .param("cron", t.cronExpr()).param("runAt", utc(t.runAt())).param("title", t.title()).param("tz", t.timezone())
                .param("params", json.writeValueAsString(t.params())).param("enabled", t.enabled()).param("next", utc(t.nextRunAt()))
                .param("by", t.createdBy()).update();
    }

    void update(Task t) {
        jdbc.sql("""
                UPDATE scheduled_task
                   SET kind = :kind, cron_expr = :cron, run_at = :runAt, title = :title, timezone = :tz, params = CAST(:params AS jsonb),
                       enabled = :enabled, next_run_at = :next, updated_at = now()
                 WHERE scheduled_task_id = :id
                """).param("id", t.id()).param("kind", t.kind()).param("cron", t.cronExpr()).param("runAt", utc(t.runAt()))
                .param("title", t.title()).param("tz", t.timezone()).param("params", json.writeValueAsString(t.params()))
                .param("enabled", t.enabled()).param("next", utc(t.nextRunAt())).update();
    }
}
