package pe.edu.pucp.tesis.spazia.scheduling.internal;

import static pe.edu.pucp.tesis.spazia.scheduling.internal.TaskStore.instant;
import static pe.edu.pucp.tesis.spazia.scheduling.internal.TaskStore.utc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.scheduling.TaskRunFinished;

/**
 * Acceso a {@code task_run} (D-16, RF-18): una fila por tarea y ventana ({@code uq_task_run_window}); el reintento reutiliza la fila
 * y sube {@code attempt} (1 a 4), así el historial muestra cada ventana con su estado final y sus intentos. El estado final (éxito, o
 * fallo sin más reintentos) publica {@link TaskRunFinished} en la misma transacción que lo fija (SPEC-022 §2.1 F).
 */
@Component
class RunStore {

    /** Ejecución de una ventana. */
    record Run(UUID id, UUID taskId, Instant scheduledFor, String status, int attempt, Instant startedAt, Instant finishedAt,
               String error, Instant retryAt) {
    }

    /** Ejecución reclamada por esta réplica, lista para correr. */
    record Claimed(UUID runId, UUID taskId, Instant scheduledFor, int attempt) {
    }

    private static final String COLUMNS =
            "task_run_id, scheduled_task_id, scheduled_for, status, attempt, started_at, finished_at, error, retry_at";

    /** Datos del evento que devuelve la actualización que cierra un intento. */
    private static final String RETURNING = """

            RETURNING r.task_run_id, r.scheduled_task_id, t.space_id, t.kind, r.status, r.scheduled_for, r.finished_at, r.retry_at
            """;

    private record Closed(TaskRunFinished event, boolean retrying) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    RunStore(JdbcClient jdbc, TransactionTemplate tx, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.events = events;
    }

    /** Abre la ventana; vacío si otra réplica ya la abrió (la restricción única es la última defensa contra el doble disparo). */
    boolean open(UUID runId, UUID taskId, Instant scheduledFor, Instant now) {
        return jdbc.sql("""
                INSERT INTO task_run (task_run_id, scheduled_task_id, scheduled_for, status, attempt, started_at)
                VALUES (:id, :t, :for, 'running', 1, :now)
                ON CONFLICT ON CONSTRAINT uq_task_run_window DO NOTHING
                """).param("id", runId).param("t", taskId).param("for", utc(scheduledFor)).param("now", utc(now)).update() == 1;
    }

    /** Reintentos vencidos, bloqueados para esta réplica; se marcan en curso con el intento siguiente. */
    List<Claimed> claimRetries(Instant now, int limit) {
        List<Claimed> due = jdbc.sql("""
                SELECT task_run_id, scheduled_task_id, scheduled_for, attempt FROM task_run
                 WHERE retry_at <= :now
                 ORDER BY retry_at
                 LIMIT :n
                 FOR UPDATE SKIP LOCKED
                """).param("now", utc(now)).param("n", limit)
                .query((rs, n) -> new Claimed(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), instant(rs, 3), rs.getInt(4) + 1))
                .list();
        for (Claimed c : due) {
            jdbc.sql("""
                    UPDATE task_run SET status = 'running', attempt = :a, retry_at = NULL, started_at = :now, finished_at = NULL
                     WHERE task_run_id = :id
                    """).param("a", c.attempt()).param("now", utc(now)).param("id", c.runId()).update();
        }
        return due;
    }

    /** Ejecuciones en curso más antiguas que {@code staleBefore}: la réplica que las corría cayó; pasan a fallidas con reintento. */
    int failStale(Instant staleBefore, Instant now) {
        return tx.execute(s -> announce(jdbc.sql("""
                UPDATE task_run r
                   SET status = 'failed', finished_at = :now, error = 'La ejecución se interrumpió antes de terminar.',
                       retry_at = CASE WHEN r.attempt <= 3 THEN CAST(:now AS timestamptz) END
                  FROM scheduled_task t
                 WHERE t.scheduled_task_id = r.scheduled_task_id AND r.status = 'running' AND r.started_at < :before
                """ + RETURNING).param("now", utc(now)).param("before", utc(staleBefore)).query((rs, n) -> closed(rs)).list()));
    }

    /** Fija el inicio real del intento justo antes de correr el manejador: la espera detrás de otras no cuenta como antigüedad (SR-02). */
    void begin(UUID runId, int attempt, Instant now) {
        jdbc.sql("UPDATE task_run SET started_at = :now WHERE task_run_id = :id AND attempt = :a AND status = 'running'")
                .param("now", utc(now)).param("id", runId).param("a", attempt).update();
    }

    void succeed(UUID runId, int attempt, Instant now) {
        finish(runId, attempt, "succeeded", null, null, now);
    }

    void skip(UUID runId, int attempt, String reason, Instant now) {
        finish(runId, attempt, "skipped", reason, null, now);
    }

    void fail(UUID runId, int attempt, String error, Instant retryAt, Instant now) {
        finish(runId, attempt, "failed", error, retryAt, now);
    }

    /** Solo cierra el intento que la llamó: una ejecución vieja, ya dada por interrumpida, no pisa al reintento (CP-13, D-16). */
    private void finish(UUID runId, int attempt, String status, String error, Instant retryAt, Instant now) {
        tx.executeWithoutResult(s -> announce(jdbc.sql("""
                UPDATE task_run r SET status = :st, finished_at = :now, error = :err, retry_at = :retry
                  FROM scheduled_task t
                 WHERE t.scheduled_task_id = r.scheduled_task_id AND r.task_run_id = :id AND r.status = 'running' AND r.attempt = :a
                """ + RETURNING).param("st", status).param("now", utc(now)).param("err", error).param("retry", utc(retryAt))
                .param("id", runId).param("a", attempt).query((rs, n) -> closed(rs)).list()));
    }

    private static Closed closed(ResultSet rs) throws SQLException {
        return new Closed(new TaskRunFinished(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                Optional.ofNullable(rs.getObject(3, UUID.class)), rs.getString(4), rs.getString(5), instant(rs, 6), instant(rs, 7)),
                rs.getObject(8) != null);
    }

    /** Un intento con reintento pendiente o una ejecución omitida no son un final que avisar. Devuelve las filas cerradas. */
    private int announce(List<Closed> closed) {
        closed.stream().filter(c -> !c.retrying() && !"skipped".equals(c.event().status()))
                .forEach(c -> events.publishEvent(c.event()));
        return closed.size();
    }

    /** Historial de una tarea por {@code (scheduled_for, id)} descendente (ix_task_run_task). */
    List<Run> page(UUID taskId, Instant beforeTs, UUID beforeId, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM task_run
                        WHERE scheduled_task_id = :t
                          AND (CAST(:ts AS timestamptz) IS NULL OR (scheduled_for, task_run_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                        ORDER BY scheduled_for DESC, task_run_id DESC
                        LIMIT :n""")
                .param("t", taskId).param("ts", utc(beforeTs)).param("id", beforeId).param("n", limit)
                .query((rs, n) -> new Run(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), instant(rs, 3), rs.getString(4),
                        rs.getInt(5), instant(rs, 6), instant(rs, 7), rs.getString(8), instant(rs, 9)))
                .list();
    }
}
