package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Boletines y sus ediciones (FE-31, NE-06). La tarea programada se escribe en {@code scheduled_task} porque {@code scheduling} no
 * publica una API de alta: es la única dependencia directa de esa tabla.
 */
@Component
class NewsletterStore {

    private static final String SELECT = "SELECT n.newsletter_id, n.space_id, n.title, n.body, n.audience::text, "
            + "n.include_latest_bulletin, n.status, n.created_by, n.created_at, n.version, n.scheduled_task_id, t.cron_expr, "
            + "t.timezone, t.next_run_at, t.enabled FROM newsletter n JOIN scheduled_task t ON t.scheduled_task_id = n.scheduled_task_id ";

    record Newsletter(UUID id, UUID spaceId, String title, String body, String audience, boolean includeBulletin, String status,
                      UUID createdBy, Instant createdAt, int version, UUID taskId, String cron, String timezone, Instant nextRunAt,
                      boolean enabled) {
    }

    record Issue(UUID id, UUID newsletterId, Instant scheduledFor, String status, int audienceCount, Instant sentAt) {
    }

    private final JdbcClient jdbc;

    NewsletterStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Newsletter> find(UUID space, UUID id) {
        return jdbc.sql(SELECT + "WHERE n.space_id = ? AND n.newsletter_id = ?").params(space, id).query(NewsletterStore::row)
                .optional();
    }

    Optional<Newsletter> findAndLock(UUID id) {
        return jdbc.sql(SELECT + "WHERE n.newsletter_id = ? FOR UPDATE OF n").param(id).query(NewsletterStore::row).optional();
    }

    List<Newsletter> page(UUID space, Instant beforeTs, UUID beforeId, int size) {
        return jdbc.sql(SELECT + "WHERE n.space_id = :space AND (CAST(:ts AS timestamptz) IS NULL "
                        + "OR (n.created_at, n.newsletter_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid))) "
                        + "ORDER BY n.created_at DESC, n.newsletter_id DESC LIMIT :n")
                .param("space", space).param("ts", utc(beforeTs)).param("id", beforeId).param("n", size)
                .query(NewsletterStore::row).list();
    }

    UUID insertTask(UUID space, String title, String cron, ZoneId zone, UUID newsletterId, Instant next, UUID createdBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO scheduled_task (scheduled_task_id, scope, space_id, kind, cron_expr, title, timezone, params, enabled, "
                        + "next_run_at, created_by) VALUES (?, 'space', ?, 'newsletter', ?, ?, ?, jsonb_build_object('newsletter_id', ?::text), "
                        + "TRUE, ?, ?)")
                .params(id, space, cron, taskTitle(title), zone.getId(), newsletterId.toString(), utc(next), createdBy).update();
        return id;
    }

    void insert(UUID id, UUID space, NewsletterInput in, UUID taskId, UUID createdBy, Instant now) {
        jdbc.sql("INSERT INTO newsletter (newsletter_id, space_id, title, body, audience, scheduled_task_id, include_latest_bulletin, "
                        + "status, created_by, created_at, version) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, 'active', ?, ?, 1)")
                .params(id, space, in.title(), in.body(), in.audience(), taskId, in.includeBulletin(), createdBy, utc(now)).update();
    }

    /** Falso si la versión esperada ya no es la vigente. */
    boolean update(Newsletter current, NewsletterInput in, int expectedVersion, Instant next) {
        int n = jdbc.sql("UPDATE newsletter SET title = ?, body = ?, audience = ?::jsonb, include_latest_bulletin = ?, "
                        + "version = version + 1 WHERE space_id = ? AND newsletter_id = ? AND version = ?")
                .params(in.title(), in.body(), in.audience(), in.includeBulletin(), current.spaceId(), current.id(), expectedVersion)
                .update();
        if (n == 1) {
            jdbc.sql("UPDATE scheduled_task SET cron_expr = ?, title = ?, next_run_at = ? WHERE scheduled_task_id = ?")
                    .params(in.schedule().cron(), taskTitle(in.title()), utc(next), current.taskId()).update();
        }
        return n == 1;
    }

    void cancel(Newsletter n) {
        jdbc.sql("UPDATE newsletter SET status = 'cancelled', version = version + 1 WHERE space_id = ? AND newsletter_id = ?")
                .params(n.spaceId(), n.id()).update();
        jdbc.sql("UPDATE scheduled_task SET enabled = FALSE, updated_at = now() WHERE scheduled_task_id = ?").param(n.taskId())
                .update();
    }

    List<UUID> pendingIssues(UUID newsletterId) {
        return jdbc.sql("SELECT issue_id FROM newsletter_issue WHERE newsletter_id = ? AND status = 'pending_approval'")
                .param(newsletterId).query(UUID.class).list();
    }

    /** Vacío si la edición de esa ventana ya existe: un reintento de la tarea no repite el envío (R7). */
    Optional<UUID> openIssue(Newsletter n, Instant scheduledFor, UUID taskRunId) {
        UUID id = UUID.randomUUID();
        int rows = jdbc.sql("INSERT INTO newsletter_issue (issue_id, newsletter_id, space_id, scheduled_for, task_run_id, status, "
                        + "audience_count) VALUES (?, ?, ?, ?, ?, 'sending', 0) ON CONFLICT (newsletter_id, scheduled_for) DO NOTHING")
                .params(id, n.id(), n.spaceId(), utc(scheduledFor), taskRunId).update();
        return rows == 1 ? Optional.of(id) : Optional.empty();
    }

    void markIssue(UUID issueId, String status, int audience, Instant sentAt) {
        jdbc.sql("UPDATE newsletter_issue SET status = ?, audience_count = ?, sent_at = ? WHERE issue_id = ?")
                .params(status, audience, utc(sentAt), issueId).update();
    }

    Optional<Issue> issue(UUID issueId) {
        return jdbc.sql("SELECT issue_id, newsletter_id, scheduled_for, status, audience_count, sent_at FROM newsletter_issue "
                + "WHERE issue_id = ?").param(issueId).query(NewsletterStore::issueRow).optional();
    }

    List<Issue> issues(UUID newsletterId, Instant beforeTs, UUID beforeId, int size) {
        return jdbc.sql("SELECT issue_id, newsletter_id, scheduled_for, status, audience_count, sent_at FROM newsletter_issue "
                        + "WHERE newsletter_id = :newsletter AND (CAST(:ts AS timestamptz) IS NULL "
                        + "OR (scheduled_for, issue_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid))) "
                        + "ORDER BY scheduled_for DESC, issue_id DESC LIMIT :n")
                .param("newsletter", newsletterId).param("ts", utc(beforeTs)).param("id", beforeId).param("n", size)
                .query(NewsletterStore::issueRow).list();
    }

    private static String taskTitle(String title) {
        return title.length() <= 80 ? title : title.substring(0, 80);
    }

    private static OffsetDateTime utc(Instant t) {
        return t == null ? null : t.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, int column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static Newsletter row(ResultSet rs, int i) throws SQLException {
        return new Newsletter(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getBoolean(6), rs.getString(7), rs.getObject(8, UUID.class), instant(rs, 9), rs.getInt(10),
                rs.getObject(11, UUID.class), rs.getString(12), rs.getString(13), instant(rs, 14), rs.getBoolean(15));
    }

    private static Issue issueRow(ResultSet rs, int i) throws SQLException {
        return new Issue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), instant(rs, 3), rs.getString(4), rs.getInt(5),
                instant(rs, 6));
    }
}
