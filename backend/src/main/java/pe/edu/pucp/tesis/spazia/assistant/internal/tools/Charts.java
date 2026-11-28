package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Proyección fija de cada herramienta graficable a series de puntos (FE-110, SPEC-020 §2.1, tabla de proyecciones): los puntos
 * salen solo del resultado guardado, nunca del modelo (R1). Los textos los pone {@link ChartCatalog}.
 */
final class Charts {

    /** Datos auxiliares para graficar que la herramienta guarda junto al resultado y que no se entregan al modelo. */
    static final String CHART_DATA = "chart_data";

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    /** Serie proyectada; {@code nameKey} es la clave del rótulo en el catálogo o {@code null} si el nombre ya es legible. */
    record Series(String nameKey, String name, List<List<Object>> points) {
    }

    private Charts() {
    }

    static List<Series> project(String tool, String chartType, Map<String, Object> data, List<String> weekdays) {
        return switch (tool) {
            case "peak_hours" -> List.of(new Series("occupancy", null, rows(data.get("peaks")).stream()
                    .map(p -> point(weekdays.get(integer(p.get("weekday")) - 1) + " " + hour(p.get("hour")), p.get("occupancy_pct")))
                    .toList()));
            case "summarize_variable" -> List.of(new Series("mean", null, rows(hidden(data).get("series")).stream()
                    .map(p -> point(p.get("ts"), p.get("value"))).toList()));
            case "compare_periods" -> List.of(period(data, "a"), period(data, "b"));
            case "hourly_profile" -> "heatmap".equals(chartType) ? heatmap(data, weekdays) : List.of(
                    new Series("p50", null, rows(data.get("hours")).stream().map(h -> point(hour(h.get("hour")), h.get("p50"))).toList()),
                    new Series("p90", null, rows(data.get("hours")).stream().map(h -> point(hour(h.get("hour")), h.get("p90"))).toList()));
            case "get_indicator" -> List.of(daily(data, rows(data.get("indicators"))));
            case "reservation_stats" -> List.of(daily(data, rows(data.get("groups")).stream()
                    .flatMap(g -> rows(g.get("indicators")).stream()).toList()));
            case "data_quality" -> List.of(new Series("completeness", null,
                    List.of(point("Completitud", data.get("completeness") instanceof Number n ? round1(n.doubleValue() * 100) : null))));
            default -> List.of();
        };
    }

    private static Series period(Map<String, Object> data, String side) {
        Map<?, ?> p = data.get(side) instanceof Map<?, ?> m ? m : Map.of();
        return new Series(side, null, List.of(point("Media", p.get("mean"))));
    }

    /** Mapa de calor: una serie por día de la semana con la mediana de cada hora (filas en orden lunes a domingo). */
    private static List<Series> heatmap(Map<String, Object> data, List<String> weekdays) {
        Map<Integer, List<List<Object>>> byDay = new LinkedHashMap<>();
        for (Map<?, ?> cell : rows(hidden(data).get("heatmap"))) {
            byDay.computeIfAbsent(integer(cell.get("weekday")), d -> new ArrayList<>()).add(point(hour(cell.get("hour")), cell.get("p50")));
        }
        List<Series> out = new ArrayList<>();
        byDay.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(e -> out.add(new Series(null, weekdays.get(e.getKey() - 1), e.getValue())));
        return out;
    }

    /** Serie diaria de un indicador; el día civil se ubica a la medianoche de la zona horaria del espacio. */
    private static Series daily(Map<String, Object> data, List<Map<?, ?>> rows) {
        ZoneId zone = ZoneId.of(String.valueOf(hidden(data).getOrDefault("timezone", "UTC")));
        List<List<Object>> points = rows.stream()
                .map(r -> point(TIME.format(LocalDate.parse(String.valueOf(r.get("day"))).atStartOfDay(zone)), r.get("value"))).toList();
        return new Series(data.get("indicator_name") == null ? "value" : null, (String) data.get("indicator_name"), points);
    }

    static String unit(Map<String, Object> data) {
        return data.get("unit") instanceof String u ? u : "";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> hidden(Map<String, Object> data) {
        return data.get(CHART_DATA) instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static List<Map<?, ?>> rows(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Map<?, ?>> out = new ArrayList<>();
        list.stream().filter(Map.class::isInstance).forEach(o -> out.add((Map<?, ?>) o));
        return out;
    }

    private static List<Object> point(Object x, Object y) {
        return Arrays.asList(x, y instanceof Number ? y : null);
    }

    private static String hour(Object h) {
        return "%02d:00".formatted(integer(h));
    }

    private static int integer(Object o) {
        return ((Number) o).intValue();
    }

    static double round1(double d) {
        return Math.round(d * 10) / 10.0;
    }
}
