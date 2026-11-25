package pe.edu.pucp.tesis.spazia.devices;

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

    /** Desfase de reloj (X-01, DLT-023): más de 120 s entre el envío y la recepción; 120 s exactos no marcan. */
    public boolean sentAtSkewed() {
        return sentAt != null && Math.abs(sentAt.until(receivedAt, java.time.temporal.ChronoUnit.MILLIS)) > 120_000L;
    }
}
