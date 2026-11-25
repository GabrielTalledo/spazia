package pe.edu.pucp.tesis.spazia.devices.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parámetros del consumidor de la cola de ingesta (03 D-05, ADR-0004, SPEC-006 R11): cada uno es una propiedad {@code spazia.ingest.*}.
 * Sin {@code queueUrl} el consumidor no arranca (por ejemplo, en el esqueleto sin nube).
 */
@ConfigurationProperties("spazia.ingest")
public record IngestProperties(
        String queueUrl,
        String sqsEndpoint,
        String region,
        Integer waitTimeSeconds,
        Integer maxMessages,
        Integer visibilityTimeoutSeconds,
        Integer idlePauseMillis,
        Circuit circuit) {

    public IngestProperties {
        region = blank(region) ? "us-east-1" : region;
        waitTimeSeconds = waitTimeSeconds == null ? 20 : waitTimeSeconds;
        maxMessages = maxMessages == null ? 10 : maxMessages;
        visibilityTimeoutSeconds = visibilityTimeoutSeconds == null ? 60 : visibilityTimeoutSeconds;
        idlePauseMillis = idlePauseMillis == null ? 1000 : idlePauseMillis;
        circuit = circuit == null ? new Circuit(null, null, null, null) : circuit;
    }

    public boolean enabled() {
        return !blank(queueUrl);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * Circuito ante fallas de dependencias (ADR-0004): ventana de llamadas, mínimo para evaluar, porcentaje de fallas que lo abre
     * y espera antes de sondear la base. Con la base caída cada intento fallido gasta un recibo, por eso abre con la primera falla.
     */
    public record Circuit(Integer slidingWindowSize, Integer minimumCalls, Integer failureRatePercent, Integer openWaitSeconds) {

        public Circuit {
            slidingWindowSize = slidingWindowSize == null ? 2 : slidingWindowSize;
            minimumCalls = minimumCalls == null ? 1 : minimumCalls;
            failureRatePercent = failureRatePercent == null ? 50 : failureRatePercent;
            openWaitSeconds = openWaitSeconds == null ? 15 : openWaitSeconds;
        }
    }
}
