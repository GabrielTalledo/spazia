package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Evento: un nodo quedó dado de baja con sus certificados revocados (FE-53, SPEC-027 R1); {@code spaceId} es el último o nulo. */
public record NodeDecommissioned(UUID nodeId, UUID spaceId) {
}
