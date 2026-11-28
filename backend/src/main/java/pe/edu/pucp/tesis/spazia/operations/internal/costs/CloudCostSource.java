package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;

/** Fuente del costo de nube del mes por servicio (SPEC-020 §2.2, FE-93); vacía si la métrica no está disponible. */
public interface CloudCostSource {

    List<ServiceCost> monthToDate(YearMonth month);

    record ServiceCost(String service, BigDecimal amountUsd, Instant asOf) {
    }
}
