package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Límite de 30 escrituras por minuto y persona en tareas e incidencias (DLT-028), sobre {@code rate_bucket} (AP-22) con ventana fija de
 * un solo {@code UPSERT}: dos réplicas nunca aceptan más que el límite.
 */
@Component
public class BoardWriteLimit {

    static final int PER_MINUTE = 30;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final JdbcClient jdbc;
    private final Clock clock;

    BoardWriteLimit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Cuenta una escritura de la persona; 429 con los segundos de espera si superó el límite del minuto. */
    public void take(UUID userId) {
        Instant now = clock.instant();
        long size = WINDOW.toMillis();
        Instant start = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
        int used = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES ('work_write', ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET
                            tokens = CASE WHEN rate_bucket.refilled_at < excluded.refilled_at THEN 1 ELSE rate_bucket.tokens + 1 END,
                            refilled_at = GREATEST(rate_bucket.refilled_at, excluded.refilled_at)
                        RETURNING tokens::int""")
                .param(userId.toString()).param(Timestamp.from(start)).query(Integer.class).single();
        if (used > PER_MINUTE) {
            throw BoardException.rateLimited(Math.max(1, Duration.between(now, start.plus(WINDOW)).toSeconds()));
        }
    }
}
