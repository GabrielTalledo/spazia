package pe.edu.pucp.tesis.spazia.shared.metrics;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/** Arma la vista de salud con métricas propias, cifras de otros módulos y estado externo; evalúa los SLO (FE-92, D-19, RNF-08 c). */
@Service
@EnableConfigurationProperties(SloProperties.class)
public class PlatformHealthService {

    private final PlatformMetrics metrics;
    private final ObjectProvider<PlatformSignals> signals;
    private final ObjectProvider<ExternalHealthSource> external;
    private final SloProperties targets;
    private final Clock clock;

    PlatformHealthService(PlatformMetrics metrics, ObjectProvider<PlatformSignals> signals,
                          ObjectProvider<ExternalHealthSource> external, SloProperties targets, Clock clock) {
        this.metrics = metrics;
        this.signals = signals;
        this.external = external;
        this.targets = targets;
        this.clock = clock;
    }

    public PlatformHealth snapshot() {
        OptionalDouble p95 = metrics.apiP95Millis();
        OptionalDouble errors = metrics.errorRate5xx();
        OptionalDouble lag = metrics.ingestLagP95Seconds();
        PlatformSignals sig = signals.getIfAvailable();
        ExternalHealthSource ext = external.getIfAvailable(ExternalHealthSource::unavailable);
        OptionalDouble availability = ext.availability7d();

        Map<String, Number> values = new LinkedHashMap<>();
        values.put("api_p95_ms", boxed(p95));
        values.put("error_rate_5xx", boxed(errors));
        values.put("ingest_lag_p95_s", boxed(lag));
        values.put("nodes_online", sig == null ? null : boxed(sig.nodesOnline()));
        values.put("nodes_total", sig == null ? null : boxed(sig.nodesTotal()));
        values.put("outbox_pending", sig == null ? null : boxed(sig.outboxPending()));

        List<PlatformHealth.Slo> slos = new ArrayList<>();
        slos.add(slo("D-19", "Latencia de la API", "p95 <= " + targets.apiP95Ms().longValue() + " ms", boxed(p95), "ms",
                "últimos 15 min", p95.isPresent() ? p95.getAsDouble() <= targets.apiP95Ms() : null));
        slos.add(slo("D-19", "Errores del servidor", "5xx <= " + targets.errorRate5xxMax() * 100 + " %", boxed(errors), "ratio",
                "últimos 15 min", errors.isPresent() ? errors.getAsDouble() <= targets.errorRate5xxMax() : null));
        slos.add(slo("RNF-01", "Retraso de la ingesta", "p95 <= " + targets.ingestLagP95Seconds().longValue() + " s", boxed(lag), "s",
                "últimos 15 min", lag.isPresent() ? lag.getAsDouble() <= targets.ingestLagP95Seconds() : null));
        slos.add(slo("RNF-08", "Disponibilidad de la API", "sonda >= " + targets.availability() * 100 + " %", boxed(availability), "ratio",
                "7 días", availability.isPresent() ? availability.getAsDouble() >= targets.availability() : null));
        return new PlatformHealth(clock.instant(), List.copyOf(slos), values, ext.alarms(), ext.probe());
    }

    private static PlatformHealth.Slo slo(String code, String name, String target, Double value, String unit, String window, Boolean met) {
        return new PlatformHealth.Slo(code, name, target, value, unit, window, met);
    }

    private static Double boxed(OptionalDouble value) {
        return value.isPresent() ? value.getAsDouble() : null;
    }

    private static Long boxed(OptionalLong value) {
        return value.isPresent() ? value.getAsLong() : null;
    }
}
