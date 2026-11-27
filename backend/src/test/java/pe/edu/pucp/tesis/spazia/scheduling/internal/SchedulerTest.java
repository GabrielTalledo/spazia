package pe.edu.pucp.tesis.spazia.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/**
 * CP-13, FE-118, DLT-017: dos réplicas que reclaman a la vez producen una sola ejecución por ventana; una falla queda en
 * {@code task_run} con su intento y su reintento; {@code operator} no programa tareas reservadas ni toca espacios ajenos.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class SchedulerTest {

    private static final String ORIGIN = "http://localhost:5173";
    private static final SchedulingProperties PROPS = new SchedulingProperties(false, 30000, 10, 60, 15, 5);

    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    TaskStore tasks;
    @Autowired
    RunStore runs;
    @Autowired
    MockMvc mvc;

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 20, CAST('{}' AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    private UUID person(String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        return id;
    }

    private UUID dueTask(UUID space, String kind, UUID by) {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        tasks.insert(new TaskStore.Task(id, "space", space, kind, null, now.plusSeconds(1), "Prueba", "America/Lima", Map.of(), true,
                now.minusSeconds(5), null, by, now));
        return id;
    }

    private TaskEngine engine(ScheduledTaskHandler handler) {
        return new TaskEngine(jdbc, tx, tasks, runs, List.of(handler), Clock.systemUTC(), PROPS);
    }

    private static ScheduledTaskHandler handler(TaskType type, AtomicInteger calls, boolean fail) {
        return new ScheduledTaskHandler() {
            @Override
            public TaskType type() {
                return type;
            }

            @Override
            public void run(TaskContext context) {
                calls.incrementAndGet();
                if (fail) {
                    throw new IllegalStateException("falla provocada");
                }
            }
        };
    }

    @Test
    @DisplayName("CP-13: dos réplicas que reclaman la misma ventana a la vez dejan una sola ejecución")
    void cp13TwoReplicasOneRun() throws Exception {
        UUID space = space();
        UUID task = dueTask(space, "notice", person("admin"));
        AtomicInteger calls = new AtomicInteger();
        TaskEngine a = engine(handler(TaskType.NOTICE, calls, false));
        TaskEngine b = engine(handler(TaskType.NOTICE, calls, false));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<Integer> fa = pool.submit(() -> {
                start.await();
                return a.tick();
            });
            Future<Integer> fb = pool.submit(() -> {
                start.await();
                return b.tick();
            });
            start.countDown();
            fa.get();
            fb.get();
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM task_run WHERE scheduled_task_id = :t AND status = 'succeeded'")
                .param("t", task).query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("SELECT count(*) FROM task_run WHERE scheduled_task_id = :t").param("t", task).query(Long.class).single())
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("FE-118: una falla queda registrada con su intento y un reintento con espera; el reintento sube el intento")
    void failureRecordsRetry() throws Exception {
        UUID task = dueTask(space(), "command", person("admin"));
        AtomicInteger calls = new AtomicInteger();
        TaskEngine engine = engine(handler(TaskType.COMMAND, calls, true));
        engine.tick();
        Map<String, Object> first = jdbc.sql("SELECT status, attempt, retry_at, error FROM task_run WHERE scheduled_task_id = :t")
                .param("t", task).query().singleRow();
        assertThat(first.get("status")).isEqualTo("failed");
        assertThat(first.get("attempt")).isEqualTo(1);
        assertThat(first.get("retry_at")).isNotNull();
        jdbc.sql("UPDATE task_run SET retry_at = now() - interval '1 second' WHERE scheduled_task_id = :t").param("t", task).update();
        engine.tick();
        Map<String, Object> second = jdbc.sql("SELECT status, attempt, retry_at FROM task_run WHERE scheduled_task_id = :t")
                .param("t", task).query().singleRow();
        assertThat(second.get("attempt")).isEqualTo(2);
        assertThat(second.get("status")).isEqualTo("failed");
        assertThat(second.get("retry_at")).isNotNull();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("DLT-017 / DLT-037: operator recibe 403 al programar una purga o en un espacio ajeno, y 404 si el espacio no existe")
    void operatorLimits() throws Exception {
        UUID own = space();
        UUID other = space();
        UUID op = person("operator");
        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (:u, :s)").param("u", op).param("s", own).update();
        var as = authentication(new UsernamePasswordAuthenticationToken(new Actor(op, "operator"), null,
                List.of(new SimpleGrantedAuthority("ROLE_operator"))));
        String purge = "{\"kind\":\"purge\",\"cron_expr\":\"0 3 * * *\",\"title\":\"Purga\"}";
        UUID draft = UUID.randomUUID();
        jdbc.sql("INSERT INTO notice (notice_id, space_id, kind, title, body, status) VALUES (:n, :s, 'info', 'Aviso', 'Texto', 'draft')")
                .param("n", draft).param("s", own).update();
        String notice = "{\"kind\":\"notice\",\"cron_expr\":\"0 8 * * 1\",\"title\":\"Aviso semanal\",\"params\":{\"notice_id\":\""
                + draft + "\"}}";
        assertThat(mvc.perform(post("/api/v1/spaces/{s}/scheduled-tasks", own).with(as).header("Origin", ORIGIN)
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(purge)).andReturn().getResponse()
                .getStatus()).isEqualTo(403);
        // DLT-037: un espacio activo fuera de la asignación responde 403; uno que no existe, 404.
        assertThat(mvc.perform(post("/api/v1/spaces/{s}/scheduled-tasks", other).with(as).header("Origin", ORIGIN)
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(notice)).andReturn().getResponse()
                .getStatus()).isEqualTo(403);
        assertThat(mvc.perform(post("/api/v1/spaces/{s}/scheduled-tasks", UUID.randomUUID()).with(as).header("Origin", ORIGIN)
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(notice)).andReturn().getResponse()
                .getStatus()).isEqualTo(404);
        assertThat(mvc.perform(post("/api/v1/spaces/{s}/scheduled-tasks", own).with(as).header("Origin", ORIGIN)
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(notice)).andReturn().getResponse()
                .getStatus()).isEqualTo(201);
    }

    private String status(UUID runId) {
        return jdbc.sql("SELECT status FROM task_run WHERE task_run_id = :id").param("id", runId).query(String.class).single();
    }

    @Test
    @DisplayName("SR-02 / CP-13: un intento viejo no pisa al reintento, y el inicio real evita que una ejecución viva se dé por interrumpida")
    void staleAttemptDoesNotOverwriteRetry() {
        UUID task = dueTask(space(), "notice", person("admin"));
        UUID run = UUID.randomUUID();
        Instant old = Instant.now().minusSeconds(3600);
        assertThat(runs.open(run, task, old, old)).isTrue();
        // Reclamada hace una hora pero aún sin empezar a correr: al fijar el inicio real ya no vence.
        runs.begin(run, 1, Instant.now());
        runs.failStale(Instant.now().minusSeconds(900), Instant.now());
        assertThat(status(run)).isEqualTo("running");
        // Vence de verdad, pasa a reintento (intento 2) y el intento 1 tardío no puede cerrarlo.
        runs.failStale(Instant.now().plusSeconds(60), Instant.now());
        assertThat(status(run)).isEqualTo("failed");
        runs.claimRetries(Instant.now().plusSeconds(1), 1000);
        assertThat(status(run)).isEqualTo("running");
        runs.succeed(run, 1, Instant.now());
        assertThat(status(run)).isEqualTo("running");
        runs.succeed(run, 2, Instant.now());
        assertThat(status(run)).isEqualTo("succeeded");
    }
}
