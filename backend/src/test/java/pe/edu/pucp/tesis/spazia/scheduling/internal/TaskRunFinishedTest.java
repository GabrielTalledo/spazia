package pe.edu.pucp.tesis.spazia.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskRunFinished;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/** SPEC-022 §2.1 F, SPEC-024 §7: el final real de una ejecución se publica una vez y lo consumen el webhook y el aviso de copia. */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@RecordApplicationEvents
class TaskRunFinishedTest {

    private static final SchedulingProperties PROPS = new SchedulingProperties(false, 30000, 100, 60, 15, 5);

    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    TaskStore tasks;
    @Autowired
    RunStore runs;
    @Autowired
    ApplicationEvents events;

    @Test
    @DisplayName("Un fallo definitivo avisa una sola vez, tras el último reintento, y llega a los dos consumidores")
    void definitiveFailureIsAnnouncedOnce() {
        UUID admin = admin();
        // Los avisos de plataforma sin espacio propio se anclan en un espacio existente.
        space();
        UUID task = dueTask("global", null, "dump", admin);
        TaskEngine engine = engine(TaskType.DUMP, true);
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(finished(task)).isEmpty();
            engine.tick();
            jdbc.sql("UPDATE task_run SET retry_at = now() - interval '1 second' WHERE scheduled_task_id = :t AND retry_at IS NOT NULL")
                    .param("t", task).update();
        }
        assertThat(finished(task)).singleElement().satisfies(e -> {
            assertThat(e.status()).isEqualTo("failed");
            assertThat(e.spaceId()).isEmpty();
            assertThat(e.kind()).isEqualTo("dump");
        });
        UUID run = finished(task).getFirst().taskRunId();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(completedListeners(run)).anyMatch(l -> l.contains("WebhookOutboxListener"))
                    .anyMatch(l -> l.contains("CountingNotices"));
            assertThat(jdbc.sql("SELECT count(*) FROM notification WHERE recipient_id = :a AND payload->>'title' = :t")
                    .param("a", admin).param("t", "Falló la copia de seguridad").query(Long.class).single()).isEqualTo(1L);
        });
    }

    @Test
    @DisplayName("El éxito de una tarea de espacio avisa con su espacio; una ejecución interrumpida sin más reintentos, como fallo")
    void successAndExhaustedStaleRunAreAnnounced() {
        UUID space = space();
        UUID admin = admin();
        UUID task = dueTask("space", space, "notice", admin);
        engine(TaskType.NOTICE, false).tick();
        assertThat(finished(task)).singleElement().satisfies(e -> {
            assertThat(e.status()).isEqualTo("succeeded");
            assertThat(e.spaceId()).contains(space);
        });

        UUID stale = dueTask("space", space, "notice", admin);
        UUID run = UUID.randomUUID();
        Instant old = Instant.now().minusSeconds(3600);
        assertThat(runs.open(run, stale, old, old)).isTrue();
        jdbc.sql("UPDATE task_run SET attempt = 4 WHERE task_run_id = :r").param("r", run).update();
        runs.failStale(Instant.now().minusSeconds(900), Instant.now());
        assertThat(finished(stale)).singleElement().satisfies(e -> assertThat(e.status()).isEqualTo("failed"));
    }

    private List<TaskRunFinished> finished(UUID task) {
        return events.stream(TaskRunFinished.class).filter(e -> e.scheduledTaskId().equals(task)).toList();
    }

    private List<String> completedListeners(UUID run) {
        return jdbc.sql("""
                SELECT listener_id FROM event_publication
                 WHERE serialized_event LIKE :r AND completion_date IS NOT NULL
                """).param("r", "%" + run + "%").query(String.class).list();
    }

    private TaskEngine engine(TaskType type, boolean fail) {
        ScheduledTaskHandler handler = new ScheduledTaskHandler() {
            @Override
            public TaskType type() {
                return type;
            }

            @Override
            public void run(TaskContext context) {
                if (fail) {
                    throw new IllegalStateException("falla provocada");
                }
            }
        };
        return new TaskEngine(jdbc, tx, tasks, runs, List.of(handler), Clock.systemUTC(), PROPS);
    }

    private UUID dueTask(String scope, UUID space, String kind, UUID by) {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        tasks.insert(new TaskStore.Task(id, scope, space, kind, null, now.minusSeconds(1), "Prueba", "America/Lima", Map.of(), true,
                now.minusSeconds(5), null, by, now));
        return id;
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 20, CAST('{}' AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    private UUID admin() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'admin', 'active')
                """).param("id", id).param("mail", id + "@example.test").update();
        return id;
    }
}
