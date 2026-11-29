package pe.edu.pucp.tesis.spazia.operations.internal.escalation;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.operations.WorkItemOverdue;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemStore;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Tarea {@code work_item_escalation} (FE-24, SPEC-029 R13, DPR-081): avisa una vez a la persona responsable (o, sin ella, a los
 * operadores del espacio) cuando la fecha local del espacio supera la fecha límite, y una vez a los administradores 24 horas después
 * si sigue abierta [SUPUESTO]. El instante de referencia es el programado de la ejecución, así se prueba con reloj fijo.
 */
@Component
class EscalationHandler implements ScheduledTaskHandler {

    private static final Duration MARGIN = Duration.ofHours(24);
    private static final int BATCH = 200;

    private record Overdue(UUID id, UUID spaceId, UUID assigneeId, String title, LocalDate dueOn, boolean reminded) {
    }

    private final JdbcClient jdbc;
    private final WorkItemStore items;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final ObjectProvider<MeterRegistry> meters;
    private MultiGauge open;

    EscalationHandler(JdbcClient jdbc, WorkItemStore items, AuditTrail audit, ApplicationEventPublisher events, TransactionTemplate tx,
                      ObjectProvider<MeterRegistry> meters) {
        this.jdbc = jdbc;
        this.items = items;
        this.audit = audit;
        this.events = events;
        this.tx = tx;
        this.meters = meters;
    }

    @Override
    public TaskType type() {
        return TaskType.WORK_ITEM_ESCALATION;
    }

    @Override
    public void run(TaskContext context) {
        Instant now = context.scheduledFor();
        tx.executeWithoutResult(s -> pending(now).forEach(item -> notify(item, now)));
        gauge();
    }

    /** Candidatas de cada etapa, bloqueadas: otra réplica las salta. Usa {@code ix_work_item_overdue}. */
    private List<Overdue> pending(Instant now) {
        return jdbc.sql("""
                SELECT w.work_item_id, w.space_id, w.assignee_id, w.title, w.due_on, w.reminded_at IS NOT NULL AS reminded
                  FROM work_item w JOIN space s ON s.space_id = w.space_id
                 WHERE w.status <> 'done' AND w.due_on IS NOT NULL AND w.due_on <= CAST(:today AS date)
                   AND (CAST(:now AS timestamptz) AT TIME ZONE s.timezone)::date > w.due_on
                   AND (w.reminded_at IS NULL OR (w.escalated_at IS NULL AND w.reminded_at <= :before))
                 ORDER BY w.due_on, w.work_item_id LIMIT :batch FOR UPDATE OF w SKIP LOCKED
                """).param("today", LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1)).param("now", now.atOffset(ZoneOffset.UTC))
                .param("before", now.minus(MARGIN).atOffset(ZoneOffset.UTC)).param("batch", BATCH)
                .query((rs, n) -> new Overdue(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getObject(5, LocalDate.class), rs.getBoolean(6)))
                .list();
    }

    private void notify(Overdue item, Instant now) {
        String stage = item.reminded() ? "escalation" : "reminder";
        List<UUID> recipients = item.reminded() ? admins() : responsible(item);
        String column = item.reminded() ? "escalated_at" : "reminded_at";
        jdbc.sql("UPDATE work_item SET " + column + " = ? WHERE space_id = ? AND work_item_id = ?")
                .params(now.atOffset(ZoneOffset.UTC), item.spaceId(), item.id()).update();
        items.event(item.id(), item.reminded() ? "escalated" : "reminder_sent", null, null, null, now);
        audit.system("operations.work_item." + stage, "work_item", item.id(), item.spaceId(), Map.of("recipients", recipients.size()));
        events.publishEvent(new WorkItemOverdue(item.id(), item.spaceId(), stage, recipients, item.title(), item.dueOn()));
        MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            registry.counter("spazia_work_items_overdue_total", "stage", stage).increment();
        }
    }

    private List<UUID> responsible(Overdue item) {
        List<UUID> assignee = item.assigneeId() == null ? List.of()
                : jdbc.sql("SELECT app_user_id FROM app_user WHERE app_user_id = ? AND status = 'active'").param(item.assigneeId())
                        .query(UUID.class).list();
        return assignee.isEmpty() ? jdbc.sql("""
                SELECT u.app_user_id FROM app_user u JOIN space_assignment a ON a.app_user_id = u.app_user_id
                 WHERE a.space_id = ? AND u.role = 'operator' AND u.status = 'active'
                """).param(item.spaceId()).query(UUID.class).list() : assignee;
    }

    private List<UUID> admins() {
        return jdbc.sql("SELECT app_user_id FROM app_user WHERE role = 'admin' AND status = 'active'").query(UUID.class).list();
    }

    /** Tareas abiertas por espacio, refrescadas en cada pasada. */
    private void gauge() {
        MeterRegistry registry = meters.getIfAvailable();
        if (registry == null) {
            return;
        }
        if (open == null) {
            open = MultiGauge.builder("spazia_work_items_open").register(registry);
        }
        open.register(jdbc.sql("SELECT space_id, count(*) FROM work_item WHERE status <> 'done' GROUP BY space_id")
                .query((rs, n) -> MultiGauge.Row.of(Tags.of("space", rs.getString(1)), rs.getInt(2))).list(), true);
    }
}
