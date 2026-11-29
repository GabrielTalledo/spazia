package pe.edu.pucp.tesis.spazia.shared;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Límite de ventana fija sobre {@code rate_bucket} (AP-22, DLT-028) con un solo {@code UPSERT}: dos réplicas nunca aceptan más que el
 * límite. Lo reutilizan los límites de escritura por persona para no copiar la misma consulta en cada módulo.
 */
@Component
public class FixedWindowLimit {

    private final JdbcClient jdbc;
    private final Clock clock;

    FixedWindowLimit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Cuenta un uso de {@code key} en {@code scope}; si superó {@code limit} en la ventana devuelve los segundos de espera. */
    public OptionalLong take(String scope, String key, int limit, Duration window) {
        Instant now = clock.instant();
        long size = window.toMillis();
        Instant start = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
        int used = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES (?, ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET
                            tokens = CASE WHEN rate_bucket.refilled_at < excluded.refilled_at THEN 1 ELSE rate_bucket.tokens + 1 END,
                            refilled_at = GREATEST(rate_bucket.refilled_at, excluded.refilled_at)
                        RETURNING tokens::int""")
                .param(scope).param(key).param(Timestamp.from(start)).query(Integer.class).single();
        return used > limit
                ? OptionalLong.of(Math.max(1, Duration.between(now, start.plus(window)).toSeconds()))
                : OptionalLong.empty();
    }
}
