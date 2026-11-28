package pe.edu.pucp.tesis.spazia.integration.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Retención del uso por hora de la API pública (SPEC-022 §2.1 E): borra cada noche lo que pasa de 90 días. Es idempotente, así que
 * varias réplicas pueden ejecutarla sin coordinarse.
 */
@Component
class IntegrationMaintenance {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration usageRetention;

    IntegrationMaintenance(JdbcClient jdbc, Clock clock,
                           @Value("${spazia.integration.public-api.usage-retention-days:90}") int usageRetentionDays) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.usageRetention = Duration.ofDays(usageRetentionDays);
    }

    @Scheduled(cron = "${spazia.integration.public-api.usage-purge-cron:0 50 3 * * *}", zone = "America/Lima")
    void purge() {
        purgeUsage(clock.instant());
    }

    /** Borra las horas anteriores al plazo contado desde {@code now}; devuelve cuántas filas quitó. */
    int purgeUsage(Instant now) {
        return jdbc.sql("DELETE FROM api_client_usage_hour WHERE hour < ?").param(Timestamp.from(now.minus(usageRetention))).update();
    }
}
