package pe.edu.pucp.tesis.spazia.occupancy;

import java.time.Instant;
import java.util.UUID;

/** Evento: se sospecha deriva del conteo de un nodo (SPEC-024 §2.1 F); {@code metric} es confidence u ok_ratio. */
public record DriftSuspected(UUID nodeId, UUID spaceId, String metric, double baseline, double current, Instant at) {
}
