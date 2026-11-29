package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Límite de 30 escrituras por minuto y persona de {@code createAssistantDraft} (DLT-028), sobre {@code rate_bucket} (AP-22) con ventana
 * fija de un solo {@code UPSERT}: dos réplicas nunca aceptan más que el límite.
 */
@Component
class DraftRateLimit {

    static final int PER_MINUTE = 30;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final JdbcClient jdbc;
    private final Clock clock;

    DraftRateLimit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Cuenta una escritura de la persona; si superó el límite del minuto devuelve los segundos de espera. */
    OptionalLong take(UUID userId) {
        Instant now = clock.instant();
        long size = WINDOW.toMillis();
        Instant start = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
        int used = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES ('ai', ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET
                            tokens = CASE WHEN rate_bucket.refilled_at < excluded.refilled_at THEN 1 ELSE rate_bucket.tokens + 1 END,
                            refilled_at = GREATEST(rate_bucket.refilled_at, excluded.refilled_at)
                        RETURNING tokens::int""")
                .param("draft:" + userId).param(Timestamp.from(start)).query(Integer.class).single();
        return used > PER_MINUTE
                ? OptionalLong.of(Math.max(1, Duration.between(now, start.plus(WINDOW)).toSeconds()))
                : OptionalLong.empty();
    }
}
