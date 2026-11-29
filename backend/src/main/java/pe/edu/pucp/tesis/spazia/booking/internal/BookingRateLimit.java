package pe.edu.pucp.tesis.spazia.booking.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Límite de 10 acciones por minuto y persona (DLT-028, DPR-088) en inscripciones, series y aceptaciones, sobre {@code rate_bucket}
 * (AP-22) con la misma ventana fija de un solo {@code UPSERT} que la API pública: dos réplicas nunca aceptan más que el límite.
 */
@Component
public class BookingRateLimit {

    /** Acción limitada; su nombre forma la clave del cubo junto con la persona. */
    public enum Action {
        EVENT_REGISTRATION, SERIES_WRITE, OFFER_ACCEPT
    }

    static final int PER_MINUTE = 10;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final JdbcClient jdbc;
    private final Clock clock;

    BookingRateLimit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Cuenta la acción; lanza 429 {@code rate_limited} con los segundos de espera si la persona superó el límite del minuto. */
    public void check(Action action, UUID userId) {
        Instant now = clock.instant();
        long size = WINDOW.toMillis();
        Instant start = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), size) * size);
        int used = jdbc.sql("""
                        INSERT INTO rate_bucket (scope, subject_key, tokens, refilled_at) VALUES ('booking_user', ?, 1, ?)
                        ON CONFLICT (scope, subject_key) DO UPDATE SET
                            tokens = CASE WHEN rate_bucket.refilled_at < excluded.refilled_at THEN 1 ELSE rate_bucket.tokens + 1 END,
                            refilled_at = GREATEST(rate_bucket.refilled_at, excluded.refilled_at)
                        RETURNING tokens::int""")
                .param(action.name().toLowerCase() + ":" + userId).param(Timestamp.from(start)).query(Integer.class).single();
        if (used > PER_MINUTE) {
            long wait = Math.max(1, Duration.between(now, start.plus(WINDOW)).toSeconds());
            throw new RateLimited(wait);
        }
    }

    /** Rechazo por exceso de ritmo; lleva los segundos para la cabecera {@code Retry-After}. */
    public static final class RateLimited extends BookingException {

        private final long retryAfterSeconds;

        RateLimited(long retryAfterSeconds) {
            super(429, "rate_limited", "Has hecho demasiadas solicitudes seguidas; espera un momento e inténtalo de nuevo.");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
