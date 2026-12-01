package pe.edu.pucp.tesis.spazia.booking;

import java.util.List;
import java.util.Map;

/**
 * Condición esperada de una franja (FE-01, NE-04): nivel de severidad del perfil histórico por hora o {@code null} con menos de cuatro
 * semanas de datos; {@code basis} es {@code hourly_profile} o {@code insufficient_data}. El nivel es de confort (UV y calor), no de
 * aforo.
 */
public record ExpectedCondition(String level, String basis, Integer weeksOfData, List<Variable> variables) {

    /** Una variable por separado (CAMBIO-021); {@code category} solo acompaña a la humedad. */
    public record Variable(String variable, Double value, String level, String category, String basis) {
    }

    public ExpectedCondition(String level, String basis, Integer weeksOfData) {
        this(level, basis, weeksOfData, List.of());
    }

    private static final Map<String, String> LABELS = Map.of("low", "Baja", "moderate", "Moderada", "high", "Alta",
            "very_high", "Muy alta", "extreme", "Extrema");

    /** Rótulo en español del nivel, el mismo de la web, para correos y partes; {@code null} sin dato o con un nivel desconocido. */
    public static String label(String level) {
        return level == null ? null : LABELS.get(level);
    }

    public static ExpectedCondition insufficient() {
        return new ExpectedCondition(null, "insufficient_data", null);
    }
}
