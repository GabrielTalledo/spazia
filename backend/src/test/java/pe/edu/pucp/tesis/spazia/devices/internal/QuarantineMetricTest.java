package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.cloudwatch.model.PutMetricDataRequest;

class QuarantineMetricTest {

    private final JdbcClient jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);

    @Test
    @SuppressWarnings("unchecked")
    void publishesQuarantinedAndCutNodesForTheAlarm() {
        CloudWatchClient cloudWatch = mock(CloudWatchClient.class);
        when(jdbc.sql(anyString()).query(Long.class).single()).thenReturn(2L);

        new QuarantineMetric(jdbc, cloudWatch).publish();

        ArgumentCaptor<Consumer<PutMetricDataRequest.Builder>> sent = ArgumentCaptor.forClass(Consumer.class);
        verify(cloudWatch).putMetricData(sent.capture());
        PutMetricDataRequest.Builder builder = PutMetricDataRequest.builder();
        sent.getValue().accept(builder);
        PutMetricDataRequest request = builder.build();
        assertThat(request.namespace()).isEqualTo("Spazia/Core");
        assertThat(request.metricData()).singleElement().satisfies(datum -> {
            assertThat(datum.metricName()).isEqualTo("QuarantinedNodes");
            assertThat(datum.value()).isEqualTo(2.0);
        });
    }

    @Test
    void doesNothingWithoutCloud() {
        new QuarantineMetric(jdbc, null).publish();
        org.mockito.Mockito.verifyNoInteractions(jdbc);
    }

    @Test
    void aCloudFailureDoesNotBreakTheSchedule() {
        CloudWatchClient cloudWatch = mock(CloudWatchClient.class);
        when(jdbc.sql(anyString()).query(Long.class).single()).thenReturn(0L);
        when(cloudWatch.putMetricData(any(Consumer.class))).thenThrow(new IllegalStateException("sin red"));

        new QuarantineMetric(jdbc, cloudWatch).publish();
    }
}
