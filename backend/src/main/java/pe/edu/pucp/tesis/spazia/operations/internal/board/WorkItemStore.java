package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Escritura de {@code work_item} y de su historial (FE-15, D-24, DLT-019) y comprobación de enlaces. Toda consulta lleva su espacio
 * (SD-07): un hijo de otro espacio no existe.
 */
@Component
public class WorkItemStore {

    private final JdbcClient jdbc;

    WorkItemStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<WorkItemRow> find(UUID spaceId, UUID id) {
        return jdbc.sql("SELECT * FROM work_item WHERE space_id = ? AND work_item_id = ?").params(spaceId, id)
                .query(WorkItemRow::map).optional();
    }

    /** Lee la tarea y bloquea su fila hasta el fin de la transacción (cierre y lista sin carreras, R10). */
    public Optional<WorkItemRow> lock(UUID spaceId, UUID id) {
        return jdbc.sql("SELECT * FROM work_item WHERE space_id = ? AND work_item_id = ? FOR UPDATE").params(spaceId, id)
                .query(WorkItemRow::map).optional();
    }

    void insert(WorkItemRow w, UUID createdBy, UUID planItemId, UUID taskRunId) {
        jdbc.sql("""
                INSERT INTO work_item (work_item_id, space_id, title, description, status, priority, assignee_id, alert_id, incident_id,
                                       asset_id, due_on, source_task, plan_item_id, task_run_id, created_by, created_at, updated_at)
                VALUES (:id, :space, :title, :description, :status, :priority, :assignee, :alert, :incident, :asset, :due, :source,
                        :plan, :run, :by, :at, :at)
                """).param("id", w.id()).param("space", w.spaceId()).param("title", w.title()).param("description", w.description())
                .param("status", w.status()).param("priority", w.priority()).param("assignee", w.assigneeId())
                .param("alert", w.alertId()).param("incident", w.incidentId()).param("asset", w.assetId()).param("due", w.dueOn())
                .param("source", w.sourceTask()).param("plan", planItemId).param("run", taskRunId).param("by", createdBy)
                .param("at", utc(w.createdAt())).update();
    }

    /** Guarda los campos editables; al cambiar la fecha límite los avisos de vencimiento vuelven a estar pendientes. */
    void update(WorkItemRow w, boolean dueChanged, Instant now) {
        jdbc.sql("""
                UPDATE work_item SET title = :title, description = :description, status = :status, priority = :priority,
                       assignee_id = :assignee, asset_id = :asset, due_on = :due, closed_at = :closed, updated_at = :now,
                       reminded_at = CASE WHEN :rearm THEN NULL ELSE reminded_at END,
                       escalated_at = CASE WHEN :rearm THEN NULL ELSE escalated_at END
                 WHERE space_id = :space AND work_item_id = :id
                """).param("title", w.title()).param("description", w.description()).param("status", w.status())
                .param("priority", w.priority()).param("assignee", w.assigneeId()).param("asset", w.assetId()).param("due", w.dueOn())
                .param("closed", w.closedAt() == null ? null : utc(w.closedAt())).param("now", utc(now)).param("rearm", dueChanged)
                .param("space", w.spaceId()).param("id", w.id()).update();
    }

    /** Fila del historial visible; actor nulo es la plataforma. */
    public void event(UUID workItemId, String kind, UUID actorId, String from, String to, Instant at) {
        jdbc.sql("""
                INSERT INTO work_item_event (event_id, work_item_id, kind, actor_id, from_value, to_value, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(UUID.randomUUID(), workItemId, kind, actorId, clip(from), clip(to), utc(at)).update();
    }

    /** Responsable válido: {@code admin} activo u {@code operator} activo asignado al espacio (R2). */
    boolean isStaffOf(UUID spaceId, UUID userId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM app_user u WHERE u.app_user_id = :user AND u.status = 'active' AND (u.role = 'admin'
                       OR (u.role = 'operator' AND EXISTS (SELECT 1 FROM space_assignment a
                                                            WHERE a.app_user_id = u.app_user_id AND a.space_id = :space))))
                """).param("user", userId).param("space", spaceId).query(Boolean.class).single();
    }

    boolean alertExists(UUID spaceId, UUID alertId) {
        return exists("SELECT EXISTS (SELECT 1 FROM alert WHERE space_id = ? AND alert_id = ?)", spaceId, alertId);
    }

    boolean incidentExists(UUID spaceId, UUID incidentId) {
        return exists("SELECT EXISTS (SELECT 1 FROM incident WHERE space_id = ? AND incident_id = ?)", spaceId, incidentId);
    }

    boolean assetUsable(UUID spaceId, UUID assetId) {
        return exists("SELECT EXISTS (SELECT 1 FROM asset WHERE space_id = ? AND asset_id = ? AND status <> 'retired')", spaceId, assetId);
    }

    boolean planRunExists(UUID taskRunId, UUID planItemId) {
        return exists("SELECT EXISTS (SELECT 1 FROM work_item WHERE task_run_id = ? AND plan_item_id = ?)", taskRunId, planItemId);
    }

    /** Tarea abierta del espacio enlazada a la alerta o la incidencia ({@code column} es una constante del código). */
    Optional<UUID> openFor(UUID spaceId, String column, UUID sourceId) {
        return jdbc.sql("SELECT work_item_id FROM work_item WHERE space_id = ? AND " + column + " = ? AND status <> 'done'")
                .params(spaceId, sourceId).query(UUID.class).optional();
    }

    /** La incidencia enlazada pasa a {@code to} solo si sigue en el estado de partida (R6). */
    void moveIncident(UUID spaceId, UUID incidentId, String from, String to, Instant now) {
        jdbc.sql("""
                UPDATE incident SET status = :to, updated_at = :now, closed_at = CAST(:closed AS timestamptz)
                 WHERE space_id = :space AND incident_id = :id AND status = :from
                """).param("to", to).param("now", utc(now)).param("closed", "resolved".equals(to) ? utc(now).toString() : null)
                .param("space", spaceId).param("id", incidentId).param("from", from).update();
    }

    private boolean exists(String sql, UUID first, UUID second) {
        return jdbc.sql(sql).params(first, second).query(Boolean.class).single();
    }

    private static OffsetDateTime utc(Instant at) {
        return at.atOffset(ZoneOffset.UTC);
    }

    private static String clip(String text) {
        return text == null || text.length() <= 120 ? text : text.substring(0, 120);
    }
}
