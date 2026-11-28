package pe.edu.pucp.tesis.spazia.occupancy.internal.quality;

import java.util.List;
import java.util.Optional;

/**
 * Señal de deriva del conteo (FE-70, SPEC-024 R13): la confianza media de 7 días baja más de 0,10 respecto de la referencia de los 7
 * días posteriores a la última activación del modelo, o la proporción {@code ok} cae por debajo de 0,70 [SUPUESTO hasta la campaña con
 * el nodo doméstico]. Sin datos de confianza no se declara deriva por esa métrica: nunca se trata un nulo como cero (R14).
 */
final class DriftDetector {

    /** Métrica que cruzó el umbral, su referencia y el valor actual. */
    record Finding(String metric, double baseline, double current) {
    }

    private final double confidenceDrop;
    private final double okRatioThreshold;

    DriftDetector(double confidenceDrop, double okRatioThreshold) {
        this.confidenceDrop = confidenceDrop;
        this.okRatioThreshold = okRatioThreshold;
    }

    /**
     * @param recentConfidence confianza media diaria de los últimos 7 días (los nulos se ignoran)
     * @param baseline confianza media de los 7 días posteriores a la activación del modelo, o nulo si aún no existe
     * @param okRatio proporción {@code ok} del día evaluado, o nulo si no hubo muestras
     */
    Optional<Finding> detect(List<Double> recentConfidence, Double baseline, Double okRatio) {
        var values = recentConfidence.stream().filter(v -> v != null).mapToDouble(Double::doubleValue).toArray();
        if (baseline != null && values.length > 0) {
            double current = java.util.Arrays.stream(values).average().orElseThrow();
            if (baseline - current > confidenceDrop + 1e-9) {
                return Optional.of(new Finding("confidence", baseline, current));
            }
        }
        if (okRatio != null && okRatio < okRatioThreshold) {
            return Optional.of(new Finding("ok_ratio", okRatioThreshold, okRatio));
        }
        return Optional.empty();
    }
}
