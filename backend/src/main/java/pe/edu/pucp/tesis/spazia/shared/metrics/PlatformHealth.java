package pe.edu.pucp.tesis.spazia.shared.metrics;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Vista de salud de la plataforma (FE-92, {@code getPlatformHealth}); los valores sin dato son {@code null} (INV-03). */
public record PlatformHealth(
        Instant generatedAt,
        List<Slo> slos,
        Map<String, Number> metrics,
        List<ExternalHealthSource.Alarm> alarms,
        ExternalHealthSource.Probe probe) {

    /** Objetivo de servicio con su valor vigente; {@code met} es {@code null} sin dato suficiente. */
    public record Slo(String code, String name, String target, Double value, String unit, String window, Boolean met) {}
}
