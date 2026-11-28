package pe.edu.pucp.tesis.spazia.space;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: el espacio publicó la versión {@code version} de su conjunto de zonas (ADR-0024 P1, FE-66). devices lo escucha y escribe el
 * Shadow {@code zones} y luego {@code config.vision.zones_version}; {@code nodeId} es nulo si aplica a todos los nodos del espacio e
 * {@code imageWidthPx} es el ancho de calibración que exige zone-set/1. Sale en la misma transacción que las filas (INV-01).
 */
public record ZoneSetPublished(UUID spaceId, int version, int imageWidthPx, UUID nodeId, Instant at) {
}
