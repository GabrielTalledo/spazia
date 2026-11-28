package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Tarea {@code maintenance_plan} (FE-18, SD-09, SPEC-024 R15): crea una orden de trabajo por cada elemento activo del plan cuya fecha
 * llegó, con origen de tarea, y adelanta su próxima fecha. Idempotente por {@code (task_run_id, plan_item_id)}: un reintento de la
 * misma ventana no duplica ni vuelve a adelantar la fecha. El plan general (sin espacio) solo se aplica en una tarea de un espacio.
 */
@Component
class MaintenancePlanHandler implements ScheduledTaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(MaintenancePlanHandler.class);

    private record Item(UUID planItemId, UUID spaceId, String title, String description, String asset, int everyDays,
                        LocalDate nextDue, UUID createdBy) {
    }

    private final JdbcClient jdbc;
    private final AuditTrail audit;

    MaintenancePlanHandler(JdbcClient jdbc, AuditTrail audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Override
    public TaskType type() {
        return TaskType.MAINTENANCE_PLAN;
    }

    @Override
    public void run(TaskContext context) {
        LocalDate today = context.scheduledFor().atZone(context.timezone()).toLocalDate();
        UUID space = context.spaceId().orElse(null);
        List<Item> due = jdbc.sql("""
                SELECT plan_item_id, space_id, title, description, asset, every_days, next_due, created_by
                FROM maintenance_plan_item
                WHERE active AND next_due <= :today
                  AND ((CAST(:space AS uuid) IS NULL AND space_id IS NOT NULL) OR space_id = CAST(:space AS uuid)
                       OR (CAST(:space AS uuid) IS NOT NULL AND space_id IS NULL))
                ORDER BY next_due, plan_item_id
                """).param("today", today).param("space", space)
                .query((rs, i) -> new Item(rs.getObject("plan_item_id", UUID.class), rs.getObject("space_id", UUID.class),
                        rs.getString("title"), rs.getString("description"), rs.getString("asset"), rs.getInt("every_days"),
                        rs.getObject("next_due", LocalDate.class), rs.getObject("created_by", UUID.class)))
                .list();
        int created = 0;
        for (Item item : due) {
            UUID target = item.spaceId() != null ? item.spaceId() : space;
            if (create(context.taskRunId(), item, target)) {
                created++;
                advance(item, today);
            }
        }
        audit.system("operations.maintenance_plan.run", "scheduled_task", context.scheduledTaskId(), space,
                Map.of("due", due.size(), "created", created));
        LOG.info("Plan de mantenimiento (ejecución {}): {} elementos vencidos, {} órdenes nuevas", context.taskRunId(), due.size(), created);
    }

    private boolean create(UUID taskRunId, Item item, UUID spaceId) {
        String description = item.asset() == null || item.asset().isBlank() ? nullToEmpty(item.description())
                : (nullToEmpty(item.description()) + " Activo: " + item.asset()).trim();
        return jdbc.sql("""
                INSERT INTO work_item (work_item_id, space_id, title, description, status, priority, created_by, due_on, plan_item_id,
                                       task_run_id, source_task)
                VALUES (?, ?, ?, ?, 'todo', 'medium', ?, ?, ?, ?, 'maintenance_plan')
                ON CONFLICT (task_run_id, plan_item_id) WHERE plan_item_id IS NOT NULL DO NOTHING
                """).param(UUID.randomUUID()).param(spaceId).param(item.title()).param(description).param(item.createdBy())
                .param(item.nextDue()).param(item.planItemId()).param(taskRunId).update() == 1;
    }

    private void advance(Item item, LocalDate today) {
        LocalDate next = item.nextDue();
        while (!next.isAfter(today)) {
            next = next.plusDays(item.everyDays());
        }
        jdbc.sql("UPDATE maintenance_plan_item SET next_due = ? WHERE plan_item_id = ?").param(next).param(item.planItemId()).update();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
