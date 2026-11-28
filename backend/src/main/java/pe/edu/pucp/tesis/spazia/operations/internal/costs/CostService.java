package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.assistant.AiSpendQuery;

/**
 * Costos del mes por servicio y proyección a fin de mes (FE-93, SPEC-020 R10, RNF-11): el gasto de IA es medido (se liquida por
 * llamada) y el de nube viene de una fuente externa con caché de una hora; sin fuente, esos servicios quedan sin cifra y no se inventan.
 * Proyección lineal: monto del mes por días del mes entre días transcurridos.
 */
@Service
class CostService {

    static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Duration CACHE_TTL = Duration.ofHours(1);

    private record Cached(Instant at, List<CloudCostSource.ServiceCost> costs) {
    }

    private final CloudCostSource cloud;
    private final AiSpendQuery ai;
    private final Clock clock;
    private final BigDecimal budgetUsd;
    private final Map<YearMonth, Cached> cache = new ConcurrentHashMap<>();

    CostService(CloudCostSource cloud, AiSpendQuery ai, Clock clock, @Value("${spazia.costs.budget-usd:100}") BigDecimal budgetUsd) {
        this.cloud = cloud;
        this.ai = ai;
        this.clock = clock;
        this.budgetUsd = budgetUsd;
    }

    /** Proyección lineal a fin de mes; nula si aún no transcurre ningún día. */
    static BigDecimal project(BigDecimal amount, int daysInMonth, int daysElapsed) {
        if (amount == null || daysElapsed <= 0) {
            return null;
        }
        return amount.multiply(BigDecimal.valueOf(daysInMonth)).divide(BigDecimal.valueOf(daysElapsed), 2, RoundingMode.HALF_UP);
    }

    Map<String, Object> summary(YearMonth month) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(LIMA));
        int inMonth = month.lengthOfMonth();
        int elapsed = month.isAfter(YearMonth.from(today)) ? 0 : month.equals(YearMonth.from(today)) ? today.getDayOfMonth() : inMonth;
        List<Map<String, Object>> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal projectedTotal = elapsed == 0 ? null : BigDecimal.ZERO;
        AiSpendQuery.AiMonthSpend spend = ai.monthSpend(month);
        BigDecimal aiUsd = spend.committedUsd().setScale(2, RoundingMode.HALF_UP);
        items.add(item("Inteligencia artificial", aiUsd, "measured", project(aiUsd, inMonth, elapsed), now));
        total = total.add(aiUsd);
        projectedTotal = add(projectedTotal, project(aiUsd, inMonth, elapsed));
        List<CloudCostSource.ServiceCost> cloudCosts = cloudCosts(month, now);
        if (cloudCosts.isEmpty()) {
            // Sin métrica no se inventa una cifra: la nube figura sin monto (SPEC-020 §2.2, INV-03).
            items.add(item("Servicios de nube", null, "estimated", null, now));
        }
        for (CloudCostSource.ServiceCost c : cloudCosts) {
            BigDecimal amount = c.amountUsd() == null ? null : c.amountUsd().setScale(2, RoundingMode.HALF_UP);
            BigDecimal projected = project(amount, inMonth, elapsed);
            items.add(item(c.service(), amount, "estimated", projected, c.asOf()));
            total = amount == null ? total : total.add(amount);
            projectedTotal = add(projectedTotal, projected);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("month", month.toString());
        body.put("items", items);
        body.put("total_usd", total);
        body.put("budget_usd", budgetUsd);
        body.put("projected_total_usd", projectedTotal);
        body.put("ai_usd", aiUsd);
        body.put("ai_reserved_usd", spend.reservedUsd());
        body.put("as_of", now);
        body.put("days_elapsed", elapsed);
        body.put("days_in_month", inMonth);
        return body;
    }

    private static BigDecimal add(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a : a.add(b);
    }

    private List<CloudCostSource.ServiceCost> cloudCosts(YearMonth month, Instant now) {
        Cached c = cache.get(month);
        if (c == null || Duration.between(c.at(), now).compareTo(CACHE_TTL) >= 0) {
            c = new Cached(now, cloud.monthToDate(month));
            cache.put(month, c);
        }
        return c.costs();
    }

    private static Map<String, Object> item(String service, BigDecimal amount, String basis, BigDecimal projected, Instant asOf) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("service", service);
        m.put("amount_usd", amount);
        m.put("basis", basis);
        m.put("projected_usd", projected);
        m.put("as_of", asOf);
        return m;
    }
}
