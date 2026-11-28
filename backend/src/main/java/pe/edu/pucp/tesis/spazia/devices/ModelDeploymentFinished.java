package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Evento: terminó el despliegue de un modelo en un nodo (SPEC-023 §2.3); {@code spaceId} vacío si el nodo no está asignado. */
public record ModelDeploymentFinished(UUID rolloutId, UUID modelVersionId, UUID nodeId, Optional<UUID> spaceId, String status,
                                      Optional<String> resultCode, Instant at) {
}
