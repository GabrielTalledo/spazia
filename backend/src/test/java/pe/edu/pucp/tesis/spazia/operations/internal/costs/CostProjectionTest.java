package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.assistant.AiSpendQuery;

/** FE-93, SPEC-020 R10, INV-03: la proyección es lineal y rotulada como estimada; sin métrica de nube no se inventa una cifra. */
class CostProjectionTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final Instant DAY_TEN = Instant.parse("2026-11-10T17:00:00Z");

    private static List<?> items(CloudCostSource cloud) {
        AiSpendQuery ai = month -> new AiSpendQuery.AiMonthSpend(month, new BigDecimal("1.5000"), BigDecimal.ZERO, Map.of());
        CostService service = new CostService(cloud, ai, Clock.fixed(DAY_TEN, ZoneOffset.UTC), new BigDecimal("100"));
        return (List<?>) service.summary(NOVEMBER).get("items");
    }

    @Test
    @DisplayName("R10: día 10 de un mes de 30 con 3,00 USD proyecta 9,00 (CALCULADO) como estimación")
    void linearProjection() {
        List<?> items = items(month -> List.of(new CloudCostSource.ServiceCost("Almacenamiento", new BigDecimal("3.00"), DAY_TEN)));
        assertThat(items).hasSize(2);
        Map<?, ?> ai = (Map<?, ?>) items.get(0);
        assertThat(ai.get("basis")).isEqualTo("measured");
        assertThat(ai.get("projected_usd")).isEqualTo(new BigDecimal("4.50"));
        Map<?, ?> cloud = (Map<?, ?>) items.get(1);
        assertThat(cloud.get("basis")).isEqualTo("estimated");
        assertThat(cloud.get("projected_usd")).isEqualTo(new BigDecimal("9.00"));
        assertThat(cloud.get("as_of")).isEqualTo(DAY_TEN);
    }

    @Test
    @DisplayName("INV-03: sin fuente de nube, el servicio queda sin monto ni proyección")
    void missingCloudSourceHasNoFigure() {
        Map<?, ?> cloud = (Map<?, ?>) items(month -> List.of()).get(1);
        assertThat(cloud.get("amount_usd")).isNull();
        assertThat(cloud.get("projected_usd")).isNull();
    }
}
