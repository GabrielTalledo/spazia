package pe.edu.pucp.tesis.spazia.devices;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: el nodo cruzó un umbral (2 de 3 lecturas de 10 s, 03 D-05). Las alertas abren con él y lo confirman con los agregados
 * (F-02, INV-11). Solo se publica una vez por mensaje y únicamente si el envío es en vivo: un {@code backfill} o un dato atrasado no
 * abre alertas (03 L573).
 */
public record ThresholdCrossed(UUID nodeId, UUID spaceId, String variable, double value, double threshold, String direction,
                               Instant readingTs, Instant receivedAt) {
}
