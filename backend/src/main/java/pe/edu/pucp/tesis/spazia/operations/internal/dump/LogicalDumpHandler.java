package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Tarea {@code dump} (SD-09, ADR-0017, SPEC-024 R16): ejecuta {@code pg_dump -Fc}, sube el archivo a {@code daily/} (y a {@code weekly/}
 * el día configurado) y registra tamaño y SHA-256. Si algo falla lanza la excepción: la ejecución termina {@code failed} (el motor
 * reintenta y avisa al administrador) y no queda fila de un respaldo que no existe. Idempotente por ejecución; el temporal se borra siempre.
 */
@Component
class LogicalDumpHandler implements ScheduledTaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(LogicalDumpHandler.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final DumpTool tool;
    private final Optional<DumpStorage> storage;
    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final DayOfWeek weeklyDay;

    LogicalDumpHandler(DumpTool tool, Optional<DumpStorage> storage, JdbcClient jdbc, AuditTrail audit,
                       @Value("${spazia.operations.dump.weekly-day:SUNDAY}") DayOfWeek weeklyDay) {
        this.tool = tool;
        this.storage = storage;
        this.jdbc = jdbc;
        this.audit = audit;
        this.weeklyDay = weeklyDay;
    }

    @Override
    public TaskType type() {
        return TaskType.DUMP;
    }

    @Override
    public void run(TaskContext context) throws Exception {
        DumpStorage target = storage.orElseThrow(() -> new IllegalStateException("No hay depósito de respaldos configurado"));
        boolean weekly = context.scheduledFor().atZone(context.timezone()).getDayOfWeek() == weeklyDay;
        List<String> prefixes = weekly ? List.of("daily", "weekly") : List.of("daily");
        List<String> pending = prefixes.stream().filter(p -> !exists(context.taskRunId(), p)).toList();
        if (pending.isEmpty()) {
            return;
        }
        Path file = Files.createTempFile("spazia-dump-", ".dump");
        try {
            Instant started = Instant.now();
            tool.dump(file);
            long size = Files.size(file);
            if (size <= 0) {
                throw new IOException("El respaldo generado está vacío");
            }
            String sha = sha256(file);
            for (String prefix : pending) {
                String key = prefix + "/spazia-" + STAMP.format(context.scheduledFor()) + "-"
                        + context.taskRunId().toString().substring(0, 8) + ".dump";
                target.put(key, file);
                record(context.taskRunId(), key, prefix, size, sha, started);
                audit.system("operations.dump.completed", "scheduled_task", context.scheduledTaskId(), null,
                        Map.of("object_key", key, "size_bytes", size, "sha256", sha));
            }
            LOG.info("Respaldo lógico de la ejecución {}: {} bytes en {}", context.taskRunId(), size, pending);
        } catch (IOException | RuntimeException e) {
            audit.system("operations.dump.failed", "scheduled_task", context.scheduledTaskId(), null,
                    Map.of("error", e.getClass().getSimpleName()));
            throw e;
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private boolean exists(UUID taskRunId, String prefix) {
        return jdbc.sql("SELECT count(*) > 0 FROM logical_dump WHERE task_run_id = ? AND prefix = ?").param(taskRunId).param(prefix)
                .query(Boolean.class).single();
    }

    private void record(UUID taskRunId, String key, String prefix, long size, String sha, Instant started) {
        jdbc.sql("""
                INSERT INTO logical_dump (logical_dump_id, task_run_id, object_key, prefix, size_bytes, sha256, started_at, finished_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """).param(UUID.randomUUID()).param(taskRunId).param(key).param(prefix).param(size).param(sha)
                .param(started.atOffset(ZoneOffset.UTC)).param(OffsetDateTime.now(ZoneOffset.UTC)).update();
    }

    private static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) {
                digest.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
