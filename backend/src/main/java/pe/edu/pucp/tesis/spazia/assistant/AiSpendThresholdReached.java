package pe.edu.pucp.tesis.spazia.assistant;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.UUID;

/** Evento: el gasto de IA de un espacio alcanzó el umbral de aviso del mes (SPEC-019 §2.4); lo consume notification. */
public record AiSpendThresholdReached(UUID spaceId, YearMonth month, int thresholdPct, BigDecimal capUsd, BigDecimal committedUsd,
                                      Instant reachedAt) {
}
