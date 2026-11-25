package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: una orden a un nodo llegó a un estado final (INV-08, R25). {@code state} es {@code succeeded}, {@code failed} o
 * {@code expired}; {@code spaceId} es el espacio asignado al nodo al emitirla (puede ser nulo). Se publica persistido (FE-58).
 */
public record CommandCompleted(UUID commandId, UUID nodeId, UUID spaceId, String state, Instant at) {
}
