package pe.edu.pucp.tesis.spazia.operations.internal.costs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataRequest;
import software.amazon.awssdk.services.cloudwatch.model.GetMetricDataResponse;
import software.amazon.awssdk.services.cloudwatch.model.MetricDataResult;

/** FE-93, SPEC-020 §2.2 (T7): la fuente real toma el último acumulado por servicio y degrada a vacío si la métrica falla. */
class CloudWatchCostSourceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-10T12:00:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("Toma el dato más reciente de cada servicio con su fecha")
    @SuppressWarnings("unchecked")
    void takesTheLatestCumulativeValuePerService() {
        CloudWatchClient client = mock(CloudWatchClient.class);
        Instant newest = Instant.parse("2026-11-10T06:00:00Z");
        when(client.getMetricData(any(Consumer.class))).thenReturn(GetMetricDataResponse.builder().metricDataResults(
                MetricDataResult.builder().label("AmazonEC2").timestamps(newest, Instant.parse("2026-11-09T06:00:00Z"))
                        .values(3.004, 2.5).build()).build());

        List<CloudCostSource.ServiceCost> costs = new CloudWatchCostSource(client, CLOCK).monthToDate(YearMonth.of(2026, 11));

        assertThat(costs).containsExactly(new CloudCostSource.ServiceCost("AmazonEC2", new BigDecimal("3.00"), newest));
    }

    @Test
    @DisplayName("Sin permiso o sin métrica, la fuente queda vacía y la vista muestra la nube sin cifra")
    @SuppressWarnings("unchecked")
    void degradesToEmptyWhenTheMetricIsUnavailable() {
        CloudWatchClient client = mock(CloudWatchClient.class);
        when(client.getMetricData(any(Consumer.class))).thenThrow(SdkClientException.create("sin acceso"));
        when(client.getMetricData(any(GetMetricDataRequest.class))).thenThrow(SdkClientException.create("sin acceso"));

        assertThat(new CloudWatchCostSource(client, CLOCK).monthToDate(YearMonth.of(2026, 11))).isEmpty();
    }
}
