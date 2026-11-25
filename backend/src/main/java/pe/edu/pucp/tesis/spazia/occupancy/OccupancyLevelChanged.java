package pe.edu.pucp.tesis.spazia.occupancy;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento de {@code occupancy} (RF-14, SPEC-006 R23): el nivel de una zona cambió de {@code previous} a {@code level} en la captura
 * {@code ts}. Solo se publica tras un cambio real con histéresis; otros módulos (alertas, avisos) lo consumen sin leer las tablas.
 */
public record OccupancyLevelChanged(UUID spaceId, UUID zoneId, Instant ts, String previous, String level) {
}
