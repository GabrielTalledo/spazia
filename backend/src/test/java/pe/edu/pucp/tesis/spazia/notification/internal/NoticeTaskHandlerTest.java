package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;

/** Tarea programada de aviso (FE-118): publica el borrador una vez, valida el aviso y no republica uno archivado. */
@SpringBootTest
class NoticeTaskHandlerTest {

    @Autowired
    NoticeTaskHandler handler;

    @Autowired
    JdbcClient jdbc;

    private UUID notice(UUID space, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO notice (notice_id, space_id, kind, title, body, status) VALUES (?, ?, 'info', 'Aviso', 'Texto', ?)")
                .param(id).param(space).param(status).update();
        return id;
    }

    private TaskContext ctx(UUID space, UUID notice) {
        return new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.of(space), Instant.now(), 1, ZoneId.of("America/Lima"),
                Map.of("notice_id", notice.toString()));
    }

    private String status(UUID id) {
        return jdbc.sql("SELECT status FROM notice WHERE notice_id = ?").param(id).query(String.class).single();
    }

    @Test
    @DisplayName("Aviso programado: publica el borrador, es idempotente y no republica uno archivado")
    void publishesDraftOnce() {
        UUID space = new NotificationFixture(jdbc).space();
        UUID draft = notice(space, "draft");
        UUID archived = notice(space, "archived");

        handler.run(ctx(space, draft));
        handler.run(ctx(space, draft));
        handler.run(ctx(space, archived));

        assertThat(status(draft)).isEqualTo("published");
        assertThat(jdbc.sql("SELECT published_at IS NOT NULL FROM notice WHERE notice_id = ?").param(draft).query(Boolean.class).single())
                .isTrue();
        assertThat(status(archived)).isEqualTo("archived");
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'notice.published' AND entity_id = ?").param(draft)
                .query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Aviso programado: rechaza al guardar un aviso ausente o de otro espacio")
    void validatesNotice() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        UUID space = fx.space();
        UUID foreign = notice(fx.space(), "draft");

        assertThat(handler.validate(space, Map.of())).hasSize(1);
        assertThat(handler.validate(space, Map.of("notice_id", foreign.toString()))).hasSize(1);
        assertThat(handler.validate(null, Map.of("notice_id", foreign.toString()))).hasSize(1);
        assertThat(handler.validate(space, Map.of("notice_id", notice(space, "draft").toString()))).isEmpty();
    }
}
