package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: el enlace de un nodo pasó a {@code online} u {@code offline} (R26, D-05). Se emite una sola vez por transición gracias a
 * {@code node.link_state}; lo consumen las alertas (F2) y la consola de dispositivos. Se publica persistido (FE-58).
 */
public record NodeStatusChanged(UUID nodeId, UUID spaceId, String state, Instant at) {
}
