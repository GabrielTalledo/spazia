package pe.edu.pucp.tesis.spazia.operations;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** DLT-025, D-18, SD-09: la purga borra en lotes de 1000 solo lo vencido y el mantenimiento de particiones corre con la identidad de la aplicación. */
@SpringBootTest
class RetentionAndPartitionsTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    List<ScheduledTaskHandler> handlers;

    private ScheduledTaskHandler handler(TaskType type) {
        return handlers.stream().filter(h -> h.type() == type).findFirst().orElseThrow();
    }

    private static ScheduledTaskHandler.TaskContext context() {
        return new ScheduledTaskHandler.TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), Instant.now(), 1,
                ZoneId.of("America/Lima"), Map.of());
    }

    @Test
    @DisplayName("DLT-025: la purga elimina las 2 500 llamadas de IA de más de 90 días en lotes y conserva las vigentes")
    void purgeRemovesOnlyExpiredRowsInBatches() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID user = SessionFixture.create(jdbc, "user").id();
        String insert = """
                INSERT INTO ai_call (ai_call_id, app_user_id, space_id, ts, status, model, reserved_cost_usd, result_id)
                SELECT gen_random_uuid(), :u, :s, now() - interval '%s', 'succeeded', 'm', 0, gen_random_uuid() FROM generate_series(1, %d)
                """;
        jdbc.sql(insert.formatted("100 days", 2500)).param("u", user).param("s", space).update();
        jdbc.sql(insert.formatted("1 day", 3)).param("u", user).param("s", space).update();

        handler(TaskType.PURGE).run(context());

        assertThat(jdbc.sql("SELECT count(*) FROM ai_call WHERE app_user_id = ?").param(user).query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    @DisplayName("SPEC-029: la purga borra las incidencias cerradas hace más de 2 años, deja su tarea sin el texto copiado y conserva las demás")
    void purgeRemovesOldClosedIncidents() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        UUID user = SessionFixture.create(jdbc, "user").id();
        UUID old = incident(space, user, "resolved", "now() - interval '25 months'");
        UUID recent = incident(space, user, "dismissed", "now() - interval '23 months'");
        UUID open = incident(space, user, "open", "NULL");
        UUID task = UUID.randomUUID();
        jdbc.sql("INSERT INTO work_item (work_item_id, space_id, title, description, status, priority, incident_id, closed_at, created_by)"
                + " VALUES (?, ?, 'Arreglo', 'Descripción de la incidencia', 'done', 'low', ?, now(), ?)").params(task, space, old, user).update();

        handler(TaskType.PURGE).run(context());

        assertThat(jdbc.sql("SELECT incident_id FROM incident WHERE space_id = ?").param(space).query(UUID.class).list())
                .containsExactlyInAnyOrder(recent, open);
        assertThat(jdbc.sql("SELECT count(*) FROM work_item WHERE work_item_id = ? AND incident_id IS NULL"
                + " AND description = ''").param(task)
                .query(Integer.class).single()).isEqualTo(1);
    }

    private UUID incident(UUID space, UUID reporter, String status, String closedAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO incident (incident_id, space_id, reporter_id, category, description, status, closed_at)"
                + " VALUES (?, ?, ?, 'other', 'Descripción de la incidencia', ?, " + closedAt + ")")
                .params(id, space, reporter, status).update();
        return id;
    }

    @Test
    @DisplayName("FE-94: cada purga programada deja una fila de auditoría del sistema con lo borrado por tabla")
    void purgeIsAudited() throws Exception {
        handler(TaskType.PURGE).run(context());
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'operations.retention.purged' AND actor_kind = 'system'")
                .query(Integer.class).single()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("D-18: el mantenimiento de particiones es idempotente y mantiene las particiones diarias de app_log")
    void partitionMaintenanceIsIdempotent() throws Exception {
        ScheduledTaskHandler handler = handler(TaskType.PARTITION_MAINTENANCE);
        handler.run(context());
        handler.run(context());
        Integer partitions = jdbc.sql("SELECT count(*) FROM pg_inherits i WHERE i.inhparent = 'public.app_log'::regclass")
                .query(Integer.class).single();
        assertThat(partitions).isGreaterThanOrEqualTo(8);
    }
}
