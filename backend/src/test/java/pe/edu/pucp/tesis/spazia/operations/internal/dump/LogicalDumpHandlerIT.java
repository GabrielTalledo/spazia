package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;

/** SPEC-024 R16 (SD-09, ADR-0017): el respaldo lógico se sube con su tamaño y SHA-256; si falla no deja fila. */
@SpringBootTest
class LogicalDumpHandlerIT {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    AuditTrail audit;

    private TaskContext context() {
        return new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), Instant.parse("2026-11-25T12:00:00Z"), 1,
                ZoneId.of("America/Lima"), Map.of());
    }

    @Test
    @DisplayName("R16: el respaldo se sube a daily/ y queda una fila con tamaño y SHA-256")
    void recordsDump() throws Exception {
        List<String> keys = new ArrayList<>();
        DumpTool tool = target -> Files.writeString(target, "contenido de respaldo");
        DumpStorage storage = (key, file) -> keys.add(key);
        TaskContext ctx = context();
        new LogicalDumpHandler(tool, Optional.of(storage), jdbc, audit, java.time.DayOfWeek.SUNDAY).run(ctx);
        assertThat(keys).hasSize(1).allMatch(k -> k.startsWith("daily/"));
        var row = jdbc.sql("SELECT size_bytes, sha256 FROM logical_dump WHERE task_run_id = ?").param(ctx.taskRunId())
                .query((rs, i) -> rs.getLong(1) + ":" + rs.getString(2)).single();
        assertThat(row).startsWith("21:").matches("21:[0-9a-f]{64}");
    }

    @Test
    @DisplayName("R16: si la herramienta falla, la tarea falla y no queda fila de un respaldo inexistente")
    void failureLeavesNoRow() {
        DumpTool tool = target -> {
            throw new java.io.IOException("pg_dump terminó con el código 1");
        };
        TaskContext ctx = context();
        var handler = new LogicalDumpHandler(tool, Optional.of((k, f) -> { }), jdbc, audit, java.time.DayOfWeek.SUNDAY);
        assertThatThrownBy(() -> handler.run(ctx)).isInstanceOf(java.io.IOException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM logical_dump WHERE task_run_id = ?").param(ctx.taskRunId()).query(Integer.class).single())
                .isZero();
    }
}
