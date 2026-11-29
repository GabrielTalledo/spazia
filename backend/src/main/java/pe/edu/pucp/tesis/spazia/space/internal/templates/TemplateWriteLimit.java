package pe.edu.pucp.tesis.spazia.space.internal.templates;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Límite de 30 escrituras por minuto y persona en las plantillas (DLT-028), sobre {@code rate_bucket} con ventana fija y un solo
 * {@code UPSERT}, como el resto de la plataforma: dos réplicas nunca aceptan más que el límite.
 */
@Component
class TemplateWriteLimit {

    static final int PER_MINUTE = 30;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final JdbcClient jdbc;
    private final Clock clock;

    TemplateWriteLimit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Cuenta una escritura; devuelve 0 si cabe o los segundos que faltan para la próxima ventana. */
    long take(UUID userId) {
        Instant now = clock.instant();
        long size = WINDOW.toMillis();
        Instant start = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
        int used = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES ('template_write', ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET
                            tokens = CASE WHEN rate_bucket.refilled_at < excluded.refilled_at THEN 1 ELSE rate_bucket.tokens + 1 END,
                            refilled_at = GREATEST(rate_bucket.refilled_at, excluded.refilled_at)
                        RETURNING tokens::int""")
                .param(userId.toString()).param(Timestamp.from(start)).query(Integer.class).single();
        return used > PER_MINUTE ? Math.max(1, Duration.between(now, start.plus(WINDOW)).toSeconds()) : 0;
    }
}
