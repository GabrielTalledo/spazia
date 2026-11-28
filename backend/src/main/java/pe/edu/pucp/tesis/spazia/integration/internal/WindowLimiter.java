package pe.edu.pucp.tesis.spazia.integration.internal;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Ventana fija compartida entre réplicas sobre {@code rate_bucket} (SPEC-022 R7, AP-22): un único {@code UPSERT} suma la petición y
 * reinicia la cuenta al cambiar de ventana, de modo que dos réplicas nunca aceptan más que el límite. {@code tokens} guarda las
 * peticiones de la ventana y {@code refilled_at}, su inicio.
 */
@Component
class WindowLimiter {

    /** Resultado: {@code used} incluye la petición actual; {@code resetSeconds} es lo que falta para la ventana siguiente. */
    record Window(boolean allowed, int limit, int used, long resetSeconds) {
        int remaining() {
            return Math.max(0, limit - used);
        }
    }

    private final JdbcClient jdbc;

    WindowLimiter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Window hit(String scope, String subject, int limit, Duration window, Instant now) {
        long size = window.toMillis();
        Instant start = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
        int used = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES (?, ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET
                            tokens = CASE WHEN rate_bucket.refilled_at < excluded.refilled_at THEN 1 ELSE rate_bucket.tokens + 1 END,
                            refilled_at = GREATEST(rate_bucket.refilled_at, excluded.refilled_at)
                        RETURNING tokens::int""")
                .param(scope).param(subject).param(Timestamp.from(start))
                .query(Integer.class).single();
        long reset = Duration.between(now, start.plus(window)).toSeconds();
        return new Window(used <= limit, limit, used, Math.max(1, reset));
    }
}
