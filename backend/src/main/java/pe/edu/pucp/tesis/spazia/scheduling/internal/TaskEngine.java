package pe.edu.pucp.tesis.spazia.scheduling.internal;

import static pe.edu.pucp.tesis.spazia.scheduling.internal.TaskStore.instant;
import static pe.edu.pucp.tesis.spazia.scheduling.internal.TaskStore.utc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Motor del planificador (D-16, AP-14, RF-18, CP-13). Cada vuelta reclama hasta {@code batchSize} ventanas vencidas con
 * {@code FOR UPDATE SKIP LOCKED}: una réplica salta las filas que otra tiene bloqueadas y la restricción {@code uq_task_run_window}
 * impide abrir dos veces la misma ventana. El reclamo es una transacción corta; el manejador corre después, fuera del bloqueo.
 * Un fallo programa hasta 3 reintentos con espera exponencial en la misma fila de {@code task_run}.
 */
class TaskEngine {

    private static final Logger LOG = LoggerFactory.getLogger(TaskEngine.class);
    private static final int MAX_ERROR = 300;

    private record Due(UUID taskId, String cronExpr, String timezone, Instant nextRunAt) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final TaskStore tasks;
    private final RunStore runs;
    private final Map<TaskType, ScheduledTaskHandler> handlers;
    private final Clock clock;
    private final SchedulingProperties props;

    TaskEngine(JdbcClient jdbc, TransactionTemplate tx, TaskStore tasks, RunStore runs, List<ScheduledTaskHandler> handlers, Clock clock,
               SchedulingProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.tasks = tasks;
        this.runs = runs;
        this.handlers = register(handlers);
        this.clock = clock;
        this.props = props;
    }

    /** Un manejador por tipo: dos para el mismo tipo impiden el arranque (SD-09). */
    static Map<TaskType, ScheduledTaskHandler> register(List<ScheduledTaskHandler> list) {
        Map<TaskType, ScheduledTaskHandler> map = new EnumMap<>(TaskType.class);
        for (ScheduledTaskHandler h : list) {
            if (map.putIfAbsent(h.type(), h) != null) {
                throw new IllegalStateException("Hay dos manejadores para el tipo de tarea " + h.type().code() + ".");
            }
        }
        return map;
    }

    /** Una vuelta del planificador; devuelve cuántas ejecuciones corrió esta réplica. */
    int tick() {
        Instant now = clock.instant();
        List<RunStore.Claimed> claimed = tx.execute(s -> {
            runs.failStale(now.minus(Duration.ofMinutes(props.staleMinutes())), now);
            List<RunStore.Claimed> list = new ArrayList<>(claimDue(now));
            list.addAll(runs.claimRetries(now, Math.max(0, props.batchSize() - list.size())));
            return list;
        });
        for (RunStore.Claimed c : claimed) {
            execute(c);
        }
        return claimed.size();
    }

    private List<RunStore.Claimed> claimDue(Instant now) {
        List<Due> due = jdbc.sql("""
                SELECT scheduled_task_id, cron_expr, timezone, next_run_at FROM scheduled_task
                 WHERE enabled AND next_run_at <= :now
                 ORDER BY next_run_at
                 LIMIT :n
                 FOR UPDATE SKIP LOCKED
                """).param("now", utc(now)).param("n", props.batchSize())
                .query((rs, n) -> new Due(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), instant(rs, 4))).list();
        List<RunStore.Claimed> claimed = new ArrayList<>();
        for (Due d : due) {
            UUID runId = UUID.randomUUID();
            if (runs.open(runId, d.taskId(), d.nextRunAt(), now)) {
                claimed.add(new RunStore.Claimed(runId, d.taskId(), d.nextRunAt(), 1));
            }
            advance(d, now);
        }
        return claimed;
    }

    /** Siguiente ventana desde ahora (tras una caída corre solo la última perdida); la fecha fija se desactiva tras abrirse. */
    private void advance(Due d, Instant now) {
        if (d.cronExpr() == null) {
            jdbc.sql("UPDATE scheduled_task SET enabled = false, last_run_at = :now, updated_at = now() WHERE scheduled_task_id = :id")
                    .param("now", utc(now)).param("id", d.taskId()).update();
            return;
        }
        Instant from = d.nextRunAt().isAfter(now) ? d.nextRunAt() : now;
        Instant next = TaskSchedule.nextAfter(d.cronExpr(), ZoneId.of(d.timezone()), from);
        jdbc.sql("UPDATE scheduled_task SET next_run_at = :next, last_run_at = :now, updated_at = now() WHERE scheduled_task_id = :id")
                .param("next", utc(next)).param("now", utc(now)).param("id", d.taskId()).update();
    }

    private void execute(RunStore.Claimed c) {
        TaskStore.Task task = tasks.find(c.taskId()).orElseThrow();
        ScheduledTaskHandler handler = handlers.get(TaskType.fromCode(task.kind()));
        if (handler == null) {
            runs.skip(c.runId(), c.attempt(), "No hay un manejador registrado para este tipo de tarea.", clock.instant());
            return;
        }
        try {
            runs.begin(c.runId(), c.attempt(), clock.instant());
            handler.run(new TaskContext(task.id(), c.runId(), Optional.ofNullable(task.spaceId()), c.scheduledFor(), c.attempt(),
                    ZoneId.of(task.timezone()), withoutNulls(task.params())));
            runs.succeed(c.runId(), c.attempt(), clock.instant());
        } catch (Exception e) {
            Instant now = clock.instant();
            Instant retryAt = c.attempt() <= 3 ? now.plus(backoff(c.attempt())) : null;
            LOG.warn("Falló la ejecución {} de la tarea {} (intento {})", c.runId(), task.id(), c.attempt(), e);
            runs.fail(c.runId(), c.attempt(), describe(e), retryAt, now);
        }
    }

    /** Espera del reintento tras el intento {@code attempt}: base, 2 × base y 4 × base. */
    Duration backoff(int attempt) {
        return Duration.ofSeconds(props.retryBaseSeconds() << (attempt - 1));
    }

    private static String describe(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) {
            return "La tarea terminó con un error inesperado.";
        }
        return m.length() <= MAX_ERROR ? m : m.substring(0, MAX_ERROR);
    }

    private static Map<String, Object> withoutNulls(Map<String, Object> params) {
        Map<String, Object> copy = new LinkedHashMap<>();
        params.forEach((k, v) -> {
            if (v != null) {
                copy.put(k, v);
            }
        });
        return copy;
    }
}
