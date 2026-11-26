package pe.edu.pucp.tesis.spazia.recommendation.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex.Level;

/**
 * Reglas versionadas de recomendación (FE-72, RF-14): protección solar según el IUV de la OMS y la Ley 30102 (RS-05), e hidratación y
 * sombra según el índice de calor. Cada regla declara su versión y su fuente; los textos por defecto son editables por espacio.
 */
final class RecommendationRules {

    static final String VERSION = "1";

    /** Recomendación candidata antes de aplicar el texto del espacio. */
    record Candidate(String code, String level, List<String> variables, String source) {
    }

    /** Textos por defecto, con {iuv} y {temperatura} como marcadores admitidos. */
    static final Map<String, String> DEFAULT_TEXTS = Map.of(
            "sunscreen", "Usa protector solar: el índice UV es {iuv}.",
            "sunglasses", "Lleva lentes con filtro UV y gorra: el índice UV es {iuv}.",
            "long_sleeves", "Cúbrete con ropa de manga larga: el índice UV es {iuv}.",
            "shade_break", "Haz pausas a la sombra: hay calor ({temperatura} °C) o radiación alta.",
            "hydration", "Hidrátate con frecuencia: la temperatura es {temperatura} °C.",
            "no_recent_data", "Aún no hay datos recientes de las condiciones; consulta al personal del espacio.");

    private RecommendationRules() {
    }

    /** Evalúa las reglas con los valores vigentes; con un valor ausente no emite lo que dependa de él. */
    static List<Candidate> evaluate(Double uv, Double temperature, Double humidity) {
        List<Candidate> out = new ArrayList<>();
        if (uv != null) {
            Level u = ComfortIndex.uvLevel(uv);
            if (uv >= 3) {
                out.add(new Candidate("sunscreen", u.ordinal() >= Level.HIGH.ordinal() ? "warning" : "caution", List.of("uv_index"),
                        "OMS · Ley 30102"));
            }
            if (uv >= 6) {
                out.add(new Candidate("sunglasses", "caution", List.of("uv_index"), "OMS"));
            }
            if (uv >= 8) {
                out.add(new Candidate("long_sleeves", "warning", List.of("uv_index"), "Ley 30102"));
            }
        }
        if (temperature != null) {
            Level heat = ComfortIndex.compute(null, temperature, humidity, null).heatLevel();
            if (heat.ordinal() >= Level.MODERATE.ordinal()) {
                out.add(new Candidate("hydration", heat.ordinal() >= Level.HIGH.ordinal() ? "warning" : "caution",
                        List.of("temperature"), "NWS"));
            }
            if (heat.ordinal() >= Level.HIGH.ordinal() || uv != null && uv >= 8) {
                out.add(new Candidate("shade_break", "warning", List.of("temperature", "uv_index"), "NWS · Ley 30102"));
            }
        }
        return out;
    }
}
