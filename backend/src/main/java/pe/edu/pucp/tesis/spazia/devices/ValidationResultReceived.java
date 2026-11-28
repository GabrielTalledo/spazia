package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/** Evento: llegó el resultado de una captura de validación (SPEC-024 §2.3); {@code payloadJson} cumple validation-result.v1. */
public record ValidationResultReceived(UUID commandId, UUID nodeId, UUID sessionId, String payloadJson, Instant at) {
}
