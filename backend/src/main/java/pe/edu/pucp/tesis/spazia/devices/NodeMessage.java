package pe.edu.pucp.tesis.spazia.devices;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Mensaje del nodo ya validado y con su origen resuelto en el servidor (INV-06, R18): {@code spaceId} sale de la asignación
 * vigente en {@code receivedAt} y nunca del cuerpo. {@code body} es el cuerpo sin los campos que pone la regla de ingesta.
 * {@code msgId}, {@code sentAt} y {@code reason} son nulos solo en la presencia, que no lleva sobre.
 */
public record NodeMessage(UUID nodeId, UUID spaceId, String kind, Instant receivedAt, UUID msgId, Instant sentAt,
                          String reason, int configVersion, String traceparent, JsonNode body) {

    /**
     * Periodo de publicación con que se mide la antigüedad en vivo (R15): {@code publishing.every_s} por defecto de {@code node-config/2}.
     * [SUPUESTO] hasta que LOTE-F1-06 guarde la configuración por versión y se lea la de {@code configVersion}.
     */
    public static final Duration DEFAULT_PUBLISHING_PERIOD = Duration.ofSeconds(60);

    /** Envío en vivo (03 L573, R15): ni {@code backfill} ni un {@code ts} con más de 2 periodos de antigüedad respecto de la recepción. */
    public boolean live(Instant ts) {
        return !"backfill".equals(reason)
                && Duration.between(ts, receivedAt).compareTo(DEFAULT_PUBLISHING_PERIOD.multipliedBy(2)) <= 0;
    }

    /** Un {@code ts} propio del contenido más de 120 s por delante de la recepción también marca el desfase (03 L579). */
    public boolean tsSkewed(Instant ts) {
        return sentAtSkewed() || ts.isAfter(receivedAt.plusSeconds(120));
    }

    /** Desfase de reloj (X-01, DLT-023): más de 120 s entre el envío y la recepción; 120 s exactos no marcan. */
    public boolean sentAtSkewed() {
        return sentAt != null && Math.abs(sentAt.until(receivedAt, java.time.temporal.ChronoUnit.MILLIS)) > 120_000L;
    }
}
