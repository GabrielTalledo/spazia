package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** SPEC-021 R15: tras migrar existe una sola tarea global de sistema {@code daily_ops_report}, activa, a las 06:00 de America/Lima. */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
class DailyOpsTaskSeedTest {

    private record Seeded(String cron, String timezone, boolean enabled, Instant nextRunAt) {
    }

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("R15: tarea global daily_ops_report sembrada una vez, 0 6 * * * en Lima, próxima ventana a las 06:00 dentro de 24 h")
    void dailyOpsTaskSeeded() {
        List<Seeded> seeded = jdbc.sql("""
                        SELECT cron_expr, timezone, enabled, next_run_at FROM scheduled_task
                         WHERE scope = 'global' AND space_id IS NULL AND kind = 'daily_ops_report' AND created_by IS NULL
                        """)
                .query((rs, i) -> new Seeded(rs.getString(1), rs.getString(2), rs.getBoolean(3),
                        rs.getObject(4, OffsetDateTime.class).toInstant()))
                .list();

        assertThat(seeded).hasSize(1);
        Seeded task = seeded.getFirst();
        assertThat(task.cron()).isEqualTo("0 6 * * *");
        assertThat(task.timezone()).isEqualTo("America/Lima");
        assertThat(task.enabled()).isTrue();
        assertThat(task.nextRunAt().atZone(ZoneId.of("America/Lima")).toLocalTime()).isEqualTo(LocalTime.of(6, 0));
        assertThat(Duration.between(Instant.now(), task.nextRunAt())).isLessThanOrEqualTo(Duration.ofDays(1));
    }
}
