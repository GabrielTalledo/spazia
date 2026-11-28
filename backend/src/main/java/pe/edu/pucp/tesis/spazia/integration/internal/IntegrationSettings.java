package pe.edu.pucp.tesis.spazia.integration.internal;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.stereotype.Component;

/**
 * Parámetros del módulo con su valor por omisión (SPEC-022 §2.1 G): plazo y esperas de los reintentos (SD-09), desactivación tras
 * entregas muertas y cuota por omisión de la API pública. Se leen aquí para que el módulo arranque igual con o sin las claves en
 * {@code application.yml}.
 */
@Component
class IntegrationSettings {

    private final Duration requestWait;
    private final List<Duration> backoff;
    private final double jitter;
    private final int maxAttempts;
    private final int disableAfterDead;
    private final String kekParameter;
    private final String environment;
    private final int defaultQuota;

    IntegrationSettings(@Value("${spazia.integration.webhook.request-wait:10s}") String requestWait,
                        @Value("${spazia.integration.webhook.backoff:60s,300s,1800s}") String backoff,
                        @Value("${spazia.integration.webhook.jitter:0.1}") double jitter,
                        @Value("${spazia.integration.webhook.max-attempts:4}") int maxAttempts,
                        @Value("${spazia.integration.webhook.disable-after-dead:10}") int disableAfterDead,
                        @Value("${spazia.integration.webhook.secret-kek-parameter:}") String kekParameter,
                        @Value("${spazia.iot.environment:dev}") String environment,
                        @Value("${spazia.integration.public-api.default-quota-per-minute:60}") int defaultQuota) {
        this.requestWait = DurationStyle.detectAndParse(requestWait);
        this.backoff = Arrays.stream(backoff.split(",")).map(String::strip).map(DurationStyle::detectAndParse).toList();
        this.jitter = jitter;
        this.maxAttempts = maxAttempts;
        this.disableAfterDead = disableAfterDead;
        this.kekParameter = kekParameter;
        this.environment = "prod".equals(environment) ? "prod" : "dev";
        this.defaultQuota = defaultQuota;
    }

    Duration requestWait() {
        return requestWait;
    }

    /** Espera tras el intento {@code attempt} (1, 2, 3...); la última se repite si hubiera más intentos que esperas. */
    Duration backoffAfter(int attempt) {
        return backoff.get(Math.min(Math.max(attempt, 1), backoff.size()) - 1);
    }

    double jitter() {
        return jitter;
    }

    int maxAttempts() {
        return maxAttempts;
    }

    int disableAfterDead() {
        return disableAfterDead;
    }

    /** Parámetro SSM de la clave maestra; en prod sin valor explícito se usa la ruta que crea la IaC. */
    String kekParameter() {
        if (!kekParameter.isBlank()) {
            return kekParameter;
        }
        return "prod".equals(environment) ? "/tesis-spazia/prod/integration/webhook-kek" : "";
    }

    String environment() {
        return environment;
    }

    int defaultQuota() {
        return defaultQuota;
    }
}
