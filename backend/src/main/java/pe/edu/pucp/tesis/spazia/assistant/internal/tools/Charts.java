package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Construye la especificación de gráfica (T-19, chart-spec.v1) solo con datos de resultados ya guardados (INV-09). */
final class Charts {

    private record Shape(String key, String x, String y, String name) {
    }

    private static final List<Shape> SHAPES = List.of(
            new Shape("hours", "hour", "p50", "Perfil por hora"),
            new Shape("peaks", "hour", "mean_occupancy", "Ocupación media"),
            new Shape("intervals", "start", "duration_minutes", "Duración (min)"),
            new Shape("indicators", "day", "value", "Indicador"));

    private Charts() {
    }

    static Optional<Map<String, Object>> series(String resultId, Map<String, Object> data) {
        for (Shape s : SHAPES) {
            if (data.get(s.key()) instanceof List<?> rows && !rows.isEmpty()) {
                List<List<Object>> points = new ArrayList<>();
                for (Object row : rows) {
                    Map<?, ?> m = (Map<?, ?>) row;
                    points.add(java.util.Arrays.asList(m.get(s.x()), m.get(s.y())));
                }
                return Optional.of(Map.of("name", s.name(), "result_id", resultId, "points", points));
            }
        }
        if (data.get("a") instanceof Map<?, ?> a && data.get("b") instanceof Map<?, ?> b) {
            return Optional.of(Map.of("name", "Media", "result_id", resultId, "points",
                    List.of(java.util.Arrays.asList(a.get("from"), a.get("mean")), java.util.Arrays.asList(b.get("from"), b.get("mean")))));
        }
        return Optional.empty();
    }

    static Map<String, Object> spec(String type, List<Map<String, Object>> series, List<String> resultIds) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("version", "chart-spec.v1");
        spec.put("chart_type", type);
        spec.put("title", series.get(0).get("name"));
        spec.put("series", series);
        spec.put("result_ids", resultIds);
        return spec;
    }
}
