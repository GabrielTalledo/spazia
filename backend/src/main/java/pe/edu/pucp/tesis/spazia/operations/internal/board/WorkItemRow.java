package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Fila de {@code work_item} y su forma {@code WorkItem} del contrato; el origen se deduce de sus enlaces (SPEC-029 R1). */
public record WorkItemRow(UUID id, UUID spaceId, String title, String description, String status, String priority, UUID assigneeId,
                          UUID alertId, UUID incidentId, UUID assetId, LocalDate dueOn, String sourceTask, Instant createdAt,
                          Instant closedAt, Instant remindedAt, Instant escalatedAt) {

    static WorkItemRow map(ResultSet rs, int row) throws SQLException {
        return new WorkItemRow(rs.getObject("work_item_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getString("title"),
                rs.getString("description"), rs.getString("status"), rs.getString("priority"), rs.getObject("assignee_id", UUID.class),
                rs.getObject("alert_id", UUID.class), rs.getObject("incident_id", UUID.class), rs.getObject("asset_id", UUID.class),
                rs.getObject("due_on", LocalDate.class), rs.getString("source_task"), instant(rs, "created_at"),
                instant(rs, "closed_at"), instant(rs, "reminded_at"), instant(rs, "escalated_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** Copia con los campos que una persona puede editar. */
    WorkItemRow edited(String newTitle, String newDescription, String newStatus, String newPriority, UUID newAssignee, UUID newAsset,
                       LocalDate newDue) {
        return new WorkItemRow(id, spaceId, newTitle, newDescription, newStatus, newPriority, newAssignee, alertId, incidentId, newAsset,
                newDue, sourceTask, createdAt, closedAt, remindedAt, escalatedAt);
    }

    public String origin() {
        if (incidentId != null) {
            return "incident";
        }
        if (alertId != null) {
            return "alert";
        }
        return sourceTask != null ? "maintenance_plan" : "manual";
    }

    /** Forma {@code WorkItem}; {@code space_id} permite al tablero de varios espacios abrir cada ficha. */
    public Map<String, Object> view() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("work_item_id", id);
        m.put("space_id", spaceId);
        m.put("title", title);
        m.put("description", description);
        m.put("status", status);
        m.put("priority", priority);
        m.put("assignee_id", assigneeId);
        m.put("alert_id", alertId);
        m.put("due_on", dueOn == null ? null : dueOn.toString());
        m.put("incident_id", incidentId);
        m.put("asset_id", assetId);
        m.put("origin", origin());
        m.put("closed_at", closedAt == null ? null : closedAt.toString());
        return m;
    }
}
