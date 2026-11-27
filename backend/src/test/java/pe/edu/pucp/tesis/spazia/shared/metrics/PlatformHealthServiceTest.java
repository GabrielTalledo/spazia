package pe.edu.pucp.tesis.spazia.shared.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** FE-92, D-19, INV-03: la vista de salud no inventa ceros y evalúa cada SLO contra su meta. */
class PlatformHealthServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC);
    private final PlatformMetrics metrics = new PlatformMetrics(new SimpleMeterRegistry(), clock, 15);
    private final SloProperties targets = new SloProperties(null, null, null, null);

    private PlatformHealthService service() {
        var beans = new StaticListableBeanFactory();
        return new PlatformHealthService(metrics, beans.getBeanProvider(PlatformSignals.class),
                beans.getBeanProvider(ExternalHealthSource.class), targets, clock);
    }

    @Test
    @DisplayName("INV-03: sin muestras suficientes todo es null y ningún SLO se declara cumplido ni incumplido")
    void noDataIsNullNotZero() {
        metrics.recordApi(Duration.ofMillis(50), 200);
        var health = service().snapshot();

        assertThat(health.metrics().values()).containsOnlyNulls();
        assertThat(health.slos()).hasSize(4).allSatisfy(s -> {
            assertThat(s.value()).isNull();
            assertThat(s.met()).isNull();
        });
        assertThat(health.probe().status()).isEqualTo("unknown");
    }

    @Test
    @DisplayName("D-19: con muestras, la latencia p95 y la tasa de 5xx se comparan con su meta")
    void evaluatesTargets() {
        for (int i = 0; i < 95; i++) {
            metrics.recordApi(Duration.ofMillis(100), 200);
        }
        for (int i = 0; i < 5; i++) {
            metrics.recordApi(Duration.ofMillis(100), 503);
        }
        var health = service().snapshot();

        assertThat(health.metrics().get("error_rate_5xx").doubleValue()).isEqualTo(0.05);
        assertThat(health.metrics().get("api_p95_ms").doubleValue()).isBetween(90.0, 130.0);
        assertThat(health.slos().get(0).met()).isTrue();
        assertThat(health.slos().get(1).met()).isFalse();
    }

    @Test
    @DisplayName("RollingWindow: los cubos de más de N minutos dejan de contar")
    void oldBucketsExpire() {
        var now = new AtomicLong(1_000_000L * 60_000L);
        Clock moving = mock(Clock.class);
        when(moving.millis()).thenAnswer(call -> now.get());
        var window = new RollingWindow(moving, 15);
        window.record(true);
        assertThat(window.sum()).containsExactly(1, 1);
        now.addAndGet(16 * 60_000L);
        assertThat(window.sum()).containsExactly(0, 0);
    }
}
