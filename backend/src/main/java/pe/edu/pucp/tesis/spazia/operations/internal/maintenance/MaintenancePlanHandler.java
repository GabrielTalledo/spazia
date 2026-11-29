package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems.NewWorkItem;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemService;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tarea {@code maintenance_plan} (FE-18, SD-09, SPEC-024 R15, SPEC-029 R12): crea una tarea por cada elemento activo del plan cuya
 * fecha llegó, con su prioridad y su lista, y adelanta la próxima fecha en la misma transacción, así un reintento no duplica
 * ({@code (task_run_id, plan_item_id)} es único). El plan general (sin espacio) solo se aplica en una tarea de un espacio.
 */
@Component
class MaintenancePlanHandler implements ScheduledTaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(MaintenancePlanHandler.class);

    private record Item(UUID planItemId, UUID spaceId, String title, String description, String asset, int everyDays,
                        LocalDate nextDue, UUID createdBy, String priority, List<String> checks) {
    }

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final WorkItemService workItems;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    MaintenancePlanHandler(JdbcClient jdbc, AuditTrail audit, WorkItemService workItems, TransactionTemplate tx, JsonMapper json) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.workItems = workItems;
        this.tx = tx;
        this.json = json;
    }

    @Override
    public TaskType type() {
        return TaskType.MAINTENANCE_PLAN;
    }

    @Override
    public void run(TaskContext context) {
        LocalDate today = context.scheduledFor().atZone(context.timezone()).toLocalDate();
        UUID space = context.spaceId().orElse(null);
        List<Item> due = due(today, space);
        int created = 0;
        for (Item item : due) {
            UUID target = item.spaceId() != null ? item.spaceId() : space;
            if (Boolean.TRUE.equals(tx.execute(s -> generate(context.taskRunId(), item, target, today)))) {
                created++;
            }
        }
        audit.system("operations.maintenance_plan.run", "scheduled_task", context.scheduledTaskId(), space,
                Map.of("due", due.size(), "created", created));
        LOG.info("Plan de mantenimiento (ejecución {}): {} elementos vencidos, {} órdenes nuevas", context.taskRunId(), due.size(), created);
    }

    private List<Item> due(LocalDate today, UUID space) {
        return jdbc.sql("""
                SELECT plan_item_id, space_id, title, description, asset, every_days, next_due, created_by, priority, checklist
                FROM maintenance_plan_item
                WHERE active AND next_due <= :today
                  AND ((CAST(:space AS uuid) IS NULL AND space_id IS NOT NULL) OR space_id = CAST(:space AS uuid)
                       OR (CAST(:space AS uuid) IS NOT NULL AND space_id IS NULL))
                ORDER BY next_due, plan_item_id
                """).param("today", today).param("space", space)
                .query((rs, i) -> new Item(rs.getObject("plan_item_id", UUID.class), rs.getObject("space_id", UUID.class),
                        rs.getString("title"), rs.getString("description"), rs.getString("asset"), rs.getInt("every_days"),
                        rs.getObject("next_due", LocalDate.class), rs.getObject("created_by", UUID.class), rs.getString("priority"),
                        json.readTree(rs.getString("checklist")).valueStream().map(JsonNode::asString).toList()))
                .list();
    }

    /** Crea la tarea y adelanta la fecha juntas; el bloqueo del elemento evita que dos ejecuciones generen el mismo periodo. */
    private boolean generate(UUID taskRunId, Item item, UUID spaceId, LocalDate today) {
        boolean stillDue = jdbc.sql("SELECT next_due FROM maintenance_plan_item WHERE plan_item_id = ? FOR UPDATE")
                .param(item.planItemId()).query(LocalDate.class).optional().filter(item.nextDue()::equals).isPresent();
        if (!stillDue) {
            return false;
        }
        String description = item.asset() == null || item.asset().isBlank() ? nullToEmpty(item.description())
                : (nullToEmpty(item.description()) + " Activo: " + item.asset()).trim();
        NewWorkItem request = new NewWorkItem(spaceId, item.title(), description,
                WorkItems.Priority.valueOf(item.priority().toUpperCase(Locale.ROOT)), item.nextDue(), null, null, null, null,
                item.checks());
        if (!workItems.createFromPlan(request, item.createdBy(), item.planItemId(), taskRunId)) {
            return false;
        }
        advance(item, today);
        return true;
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
