package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataResponse;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataQuery;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataResult;

/**
 * Costo de nube real del mes por servicio (FE-93, SPEC-020 §2.2): lee {@code AWS/Billing EstimatedCharges} por {@code ServiceName}
 * en us-east-1 con {@code GetMetricData}. La métrica es acumulada en el mes, así que vale su último dato. Si la métrica no existe
 * (alertas de facturación sin activar) o la llamada falla, degrada a lista vacía y la vista muestra el costo sin cifra.
 */
class CloudWatchCostSource implements CloudCostSource {

    private static final Logger LOG = LoggerFactory.getLogger(CloudWatchCostSource.class);
    private static final String SEARCH =
            "SEARCH('{AWS/Billing,Currency,ServiceName} MetricName=\"EstimatedCharges\" Currency=\"USD\"', 'Maximum', 21600)";

    private final CloudWatchClient cloudWatch;
    private final Clock clock;

    CloudWatchCostSource(CloudWatchClient cloudWatch, Clock clock) {
        this.cloudWatch = cloudWatch;
        this.clock = clock;
    }

    @Override
    public List<ServiceCost> monthToDate(YearMonth month) {
        Instant start = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant monthEnd = month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant now = clock.instant();
        Instant end = now.isBefore(monthEnd) ? now : monthEnd;
        if (!end.isAfter(start)) {
            return List.of();
        }
        try {
            GetMetricDataResponse response = cloudWatch.getMetricData(b -> b.startTime(start).endTime(end)
                    .metricDataQueries(MetricDataQuery.builder().id("charges").expression(SEARCH)
                            .label("${PROP('Dim.ServiceName')}").returnData(true).build()));
            List<ServiceCost> out = new ArrayList<>();
            for (MetricDataResult r : response.metricDataResults()) {
                latest(r).ifPresent(out::add);
            }
            return out;
        } catch (SdkException e) {
            LOG.warn("Costo de nube no disponible: {}", e.getClass().getSimpleName());
            return List.of();
        }
    }

    /** Último valor de la serie (la respuesta viene de la marca más reciente a la más antigua). */
    private static Optional<ServiceCost> latest(MetricDataResult r) {
        if (r.values().isEmpty() || r.label() == null || r.label().isBlank()) {
            return Optional.empty();
        }
        int newest = 0;
        for (int i = 1; i < r.timestamps().size(); i++) {
            if (r.timestamps().get(i).isAfter(r.timestamps().get(newest))) {
                newest = i;
            }
        }
        BigDecimal amount = BigDecimal.valueOf(r.values().get(newest)).setScale(2, RoundingMode.HALF_UP);
        return Optional.of(new ServiceCost(r.label(), amount, r.timestamps().get(newest)));
    }
}
