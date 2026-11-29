package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SPEC-024 R15 (SD-09): el plan de mantenimiento crea una orden por elemento vencido y no repite en la misma ejecución. */
@SpringBootTest
class MaintenancePlanHandlerIT {

    @Autowired
    MaintenancePlanHandler handler;
    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("R15: dos elementos vencidos, dos ejecuciones con el mismo identificador, dos órdenes y fecha avanzada")
    void createsOnceAndAdvances() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID admin = SessionFixture.create(jdbc, "admin").id();
        LocalDate today = LocalDate.now(ZoneId.of("America/Lima"));
        UUID first = item(space, admin, today.minusDays(1), 7);
        item(space, admin, today, 30);
        item(space, admin, today.plusDays(5), 30);
        TaskContext ctx = new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.of(space), Instant.now(), 1,
                ZoneId.of("America/Lima"), Map.of());
        handler.run(ctx);
        handler.run(ctx);
        assertThat(jdbc.sql("SELECT count(*) FROM work_item WHERE task_run_id = ?").param(ctx.taskRunId()).query(Integer.class).single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT next_due FROM maintenance_plan_item WHERE plan_item_id = ?").param(first).query(LocalDate.class).single())
                .isAfter(today);
    }

    @Test
    @DisplayName("SPEC-029 R12: la tarea nace con la prioridad y la lista del elemento, una sola por periodo")
    void copiesPriorityAndChecklist() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID plan = item(space, SessionFixture.create(jdbc, "admin").id(), LocalDate.of(2026, 1, 5), 30);
        jdbc.sql("UPDATE maintenance_plan_item SET priority = 'high', checklist = '[\"Limpiar\",\"Probar\"]'::jsonb WHERE plan_item_id = ?")
                .param(plan).update();
        Instant at = Instant.parse("2026-01-05T15:00:00Z");
        TaskContext ctx = new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.of(space), at, 1,
                ZoneId.of("America/Lima"), Map.of());
        handler.run(ctx);
        handler.run(ctx);
        assertThat(jdbc.sql("""
                SELECT w.priority || ' ' || w.due_on || ' ' || count(k.check_id) FROM work_item w
                  JOIN work_item_check k ON k.work_item_id = w.work_item_id WHERE w.plan_item_id = ? GROUP BY w.work_item_id
                """).param(plan).query(String.class).list()).containsExactly("high 2026-01-05 2");
    }

    private UUID item(UUID space, UUID by, LocalDate due, int every) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO maintenance_plan_item (plan_item_id, space_id, title, every_days, next_due, created_by)
                VALUES (?, ?, 'Revisar luminarias', ?, ?, ?)
                """).param(id).param(space).param(every).param(due).param(by).update();
        return id;
    }
}
