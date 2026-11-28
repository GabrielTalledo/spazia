package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * Puntuación de una sesión de validación (FE-69, SPEC-024 R11, R12): error absoluto medio, error relativo medio y cobertura por zona,
 * contra el conteo manual de la misma ventana. Sin conteo manual no hay puntuación: nunca se completa con ceros ni se extrapola.
 */
final class ValidationScoring {

    /** Resultado de una sesión; los campos son nulos cuando no hay base para calcularlos. */
    record Score(Double mae, Double mape, Double coverage) {
    }

    private ValidationScoring() {
    }

    /** {@code auto}: media automática por zona; {@code manual}: conteo manual por zona. Solo se comparan las zonas presentes en ambos. */
    static Score session(Map<String, Double> auto, Map<String, Integer> manual) {
        if (manual == null || manual.isEmpty() || auto == null || auto.isEmpty()) {
            return new Score(null, null, null);
        }
        List<String> both = auto.keySet().stream().filter(manual::containsKey).toList();
        if (both.isEmpty()) {
            return new Score(null, null, 0.0);
        }
        double abs = both.stream().mapToDouble(z -> Math.abs(auto.get(z) - manual.get(z))).average().orElse(0);
        OptionalDouble rel = both.stream().filter(z -> manual.get(z) > 0)
                .mapToDouble(z -> Math.abs(auto.get(z) - manual.get(z)) / manual.get(z)).average();
        return new Score(round(abs, 1000), rel.isPresent() ? round(rel.getAsDouble(), 10000) : null,
                round((double) both.size() / auto.size(), 10000));
    }

    /** Media de los valores presentes de las sesiones con puntuación, o nulo si ninguna la tiene. */
    static Double mean(List<Double> values) {
        return values.stream().filter(v -> v != null).mapToDouble(Double::doubleValue).average().isPresent()
                ? round(values.stream().filter(v -> v != null).mapToDouble(Double::doubleValue).average().getAsDouble(), 10000) : null;
    }

    /** Cobertura de la campaña: sesiones con conteo manual sobre las planificadas, sin extrapolar. */
    static double campaignCoverage(int withManual, int planned) {
        return planned == 0 ? 0.0 : round((double) withManual / planned, 10000);
    }

    private static double round(double value, double scale) {
        return Math.round(value * scale) / scale;
    }
}
