package pe.edu.pucp.tesis.spazia.assistant;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;

/** Consulta del gasto mensual de IA por espacio para el panel de costos de operations (SPEC-019 §2.2, SPEC-020, FE-93). */
public interface AiSpendQuery {

    AiMonthSpend monthSpend(YearMonth month);

    record AiMonthSpend(YearMonth month, BigDecimal committedUsd, BigDecimal reservedUsd, Map<UUID, BigDecimal> committedBySpace) {
    }
}
