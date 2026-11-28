package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Registra cada bloqueo con su capa y motivo, nunca con el texto (SPEC-019 R3, R13). */
@Component
class GuardLog {

    private final JdbcClient jdbc;
    private final MeterRegistry meters;
    private final Clock clock;

    GuardLog(JdbcClient jdbc, MeterRegistry meters, Clock clock) {
        this.jdbc = jdbc;
        this.meters = meters;
        this.clock = clock;
    }

    void block(String layer, String reason, String role, UUID user, UUID space, UUID question) {
        jdbc.sql("""
                        INSERT INTO ai_block_event (ai_block_event_id, ts, feature, layer, reason_code, role, app_user_id, space_id,
                                                    ai_question_id) VALUES (?, ?, 'assistant', ?, ?, ?, ?, ?, ?)""")
                .param(UUID.randomUUID()).param(Timestamp.from(clock.instant())).param(layer).param(reason).param(role)
                .param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, user)).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, space)).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, question)).update();
        meters.counter("spazia_ai_blocks_total", "layer", layer).increment();
    }
}
