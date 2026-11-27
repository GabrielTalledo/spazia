package pe.edu.pucp.tesis.spazia.shared.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.util.OptionalDouble;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Registro de las señales de servicio (D-19, DLT-020): latencia y errores de la API y retraso de la ingesta, en Micrometer con
 * percentiles de ventana móvil. Sin datos devuelve vacío: una métrica ausente no es 0 (INV-03).
 */
@Component
public class PlatformMetrics {

    static final String API_TIMER = "spazia_api_request_seconds";
    static final String INGEST_LAG_TIMER = "spazia_ingest_lag_seconds";
    private static final long MIN_SAMPLES = 20;

    private final Timer apiTimer;
    private final Timer ingestLag;
    private final RollingWindow window;
    private final RollingWindow lagWindow;

    PlatformMetrics(MeterRegistry registry, Clock clock, @Value("${spazia.metrics.window-minutes:15}") int windowMinutes) {
        Duration expiry = Duration.ofMinutes(windowMinutes);
        this.apiTimer = Timer.builder(API_TIMER).description("Latencia de la API (D-19)")
                .publishPercentiles(0.95).distributionStatisticExpiry(expiry).distributionStatisticBufferLength(3).register(registry);
        this.ingestLag = Timer.builder(INGEST_LAG_TIMER).description("Retraso entre la medición y su proceso en el núcleo")
                .publishPercentiles(0.95).distributionStatisticExpiry(expiry).distributionStatisticBufferLength(3).register(registry);
        this.window = new RollingWindow(clock, windowMinutes);
        this.lagWindow = new RollingWindow(clock, windowMinutes);
    }

    /** Registra una petición de la API terminada con su estado HTTP. */
    public void recordApi(Duration elapsed, int status) {
        apiTimer.record(elapsed);
        window.record(status >= 500);
    }

    /** Registra el retraso de un mensaje de ingesta desde su marca de tiempo hasta su proceso. */
    public void recordIngestLag(Duration lag) {
        if (!lag.isNegative()) {
            ingestLag.record(lag);
            lagWindow.record(false);
        }
    }

    OptionalDouble apiP95Millis() {
        return window.sum()[0] < MIN_SAMPLES ? OptionalDouble.empty() : p95(apiTimer, TimeUnit.MILLISECONDS);
    }

    OptionalDouble ingestLagP95Seconds() {
        return lagWindow.sum()[0] < MIN_SAMPLES ? OptionalDouble.empty() : p95(ingestLag, TimeUnit.SECONDS);
    }

    /** Fracción de peticiones 5xx en la ventana; vacío con menos de 20 peticiones (sin muestra suficiente no se afirma). */
    OptionalDouble errorRate5xx() {
        long[] sum = window.sum();
        return sum[0] < MIN_SAMPLES ? OptionalDouble.empty() : OptionalDouble.of((double) sum[1] / sum[0]);
    }

    private static OptionalDouble p95(Timer timer, TimeUnit unit) {
        for (var p : timer.takeSnapshot().percentileValues()) {
            if (Math.abs(p.percentile() - 0.95) < 1e-9) {
                return OptionalDouble.of(p.value(unit));
            }
        }
        return OptionalDouble.empty();
    }
}
