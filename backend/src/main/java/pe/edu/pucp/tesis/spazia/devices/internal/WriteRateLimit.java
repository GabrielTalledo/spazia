package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Límite de escrituras de flota por persona (DLT-028): 30 por minuto en modos, despliegue escalonado, baja y rotación, con el
 * mismo cubo de fichas de {@code rate_bucket} que las órdenes ({@link CommandController}). Si se agota, lanza
 * {@link WriteRateLimited} con los segundos de espera, que cada base de rutas convierte en 429 con {@code Retry-After}.
 */
@Component
public class WriteRateLimit {

    static final RateBuckets.Limit PER_USER = new RateBuckets.Limit("fleet_write", 30, 30.0 / 60);
    /** Una ficha vuelve cada 2 s con 30 por minuto. */
    static final int RETRY_AFTER_SECONDS = 2;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    WriteRateLimit(JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** Consume una ficha de la persona o lanza {@link WriteRateLimited}. */
    public void take(UUID userId) {
        Boolean granted = transaction.execute(s -> new RateBuckets(jdbc).take(PER_USER, String.valueOf(userId), clock.instant()));
        if (!Boolean.TRUE.equals(granted)) {
            throw new WriteRateLimited(RETRY_AFTER_SECONDS);
        }
    }
}
