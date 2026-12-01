package pe.edu.pucp.tesis.spazia.reporting.internal.analysis;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;

/**
 * Cálculos puros del análisis de un espacio (CAMBIO-022) sobre valores por minuto: la clave de cada serie es el minuto desde la
 * época. Un minuto sin dato no existe en el mapa y nunca cuenta como cero.
 */
final class AnalysisCalculator {

    /** Hueco sin datos que no corta una racha sobre el umbral ni la comparación de categorías. */
    static final int GAP_MINUTES = 5;
    static final int JUMP_WINDOW_MINUTES = 15;
    /** Un minuto con índice UV 1 equivale a 25 mW/m² durante 60 s, es decir 0,015 SED. */
    static final double SED_PER_UVI_MINUTE = 0.015;
    static final int UV_FROM_HOUR = 6;
    static final int UV_TO_HOUR = 18;

    static final String UV = "uv_index";
    static final String TEMPERATURE = "temperature";
    static final String HUMIDITY = "relative_humidity";
    static final String HEAT = "heat_index";
    static final String OCCUPANCY = "occupancy";

    private static final List<String> HEAT_LEVELS =
            List.of("none", "caution", "extreme_caution", "danger", "extreme_danger");

    /** Categoría del catálogo: se aplica hasta {@code max} incluido. */
    record Category(String name, double max) {
    }

    record Point(Instant ts, double mean, double min, double max, int minutes) {
    }

    record CategoryTime(String level, int minutes) {
    }

    record Day(LocalDate date, String variable, int minutes, int covered, int expected, double min, Instant minAt, double max,
               Instant maxAt, double mean, Integer minutesAbove, Integer longestRun, Integer categoryChanges, Integer jumps,
               Double doseSed, List<CategoryTime> categories) {
    }

    record Episode(String kind, Instant startsAt, Instant endsAt, int minutes, Double peak, Instant peakAt, Integer peopleMax) {
    }

    record Condition(String kind, int occupiedMinutes, int highMinutes, Double peopleMean, Integer peopleMax) {
    }

    /** Racha de minutos sobre el umbral: primer y último minuto y cuántos tienen dato sobre él. */
    record Run(long first, long last, int minutes) {
    }

    private AnalysisCalculator() {
    }

    static long minuteOf(Instant ts) {
        return Math.floorDiv(ts.getEpochSecond(), 60);
    }

    static Instant instantOf(long minute) {
        return Instant.ofEpochSecond(minute * 60);
    }

    static NavigableMap<Long, Double> heatIndex(NavigableMap<Long, Double> temperature, NavigableMap<Long, Double> humidity) {
        NavigableMap<Long, Double> out = new TreeMap<>();
        temperature.forEach((m, t) -> {
            Double h = humidity.get(m);
            if (h != null) {
                out.put(m, ComfortIndex.heatIndexCelsius(t, h));
            }
        });
        return out;
    }

    /** Nombre de la categoría de un valor; nulo si la variable no tiene categorías. */
    static String category(String variable, double value, List<Category> catalog) {
        if (UV.equals(variable)) {
            return ComfortIndex.uvLevel(value).code();
        }
        if (HEAT.equals(variable)) {
            return HEAT_LEVELS.get(ComfortIndex.heatLevel(value).ordinal());
        }
        if (catalog == null || catalog.isEmpty()) {
            return null;
        }
        return catalog.stream().filter(c -> value <= c.max()).findFirst().orElse(catalog.getLast()).name();
    }

    static List<Point> hourly(NavigableMap<Long, Double> series, ZoneId zone) {
        List<Point> out = new ArrayList<>();
        group(series, m -> instantOf(m).atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant()).forEach((hour, values) -> {
            var s = values.values().stream().mapToDouble(Double::doubleValue).summaryStatistics();
            out.add(new Point(hour, round(s.getAverage()), round(s.getMin()), round(s.getMax()), (int) s.getCount()));
        });
        return out;
    }

    /** Rachas de minutos marcados; un minuto medido y no marcado la cierra, igual que un hueco de más de 5 minutos. */
    static List<Run> runs(NavigableMap<Long, Boolean> flags) {
        List<Run> out = new ArrayList<>();
        Run open = null;
        for (var e : flags.entrySet()) {
            long m = e.getKey();
            if (open != null && (!e.getValue() || m - open.last() - 1 > GAP_MINUTES)) {
                out.add(open);
                open = null;
            }
            if (e.getValue()) {
                open = open == null ? new Run(m, m, 1) : new Run(open.first(), m, open.minutes() + 1);
            }
        }
        if (open != null) {
            out.add(open);
        }
        return out;
    }

    static NavigableMap<Long, Boolean> above(NavigableMap<Long, Double> series, double threshold) {
        NavigableMap<Long, Boolean> out = new TreeMap<>();
        series.forEach((m, v) -> out.put(m, v >= threshold));
        return out;
    }

    static NavigableMap<Long, Boolean> both(NavigableMap<Long, Boolean> a, NavigableMap<Long, Boolean> b) {
        NavigableMap<Long, Boolean> out = new TreeMap<>();
        a.forEach((m, v) -> {
            Boolean other = b.get(m);
            if (other != null) {
                out.put(m, v && other);
            }
        });
        return out;
    }

    /** Cambios bruscos: una diferencia de al menos {@code delta} dentro de 15 minutos cuenta una sola vez. */
    static int jumps(NavigableMap<Long, Double> series, double delta) {
        Deque<Map.Entry<Long, Double>> window = new ArrayDeque<>();
        int count = 0;
        for (var e : series.entrySet()) {
            while (!window.isEmpty() && e.getKey() - window.peekFirst().getKey() > JUMP_WINDOW_MINUTES) {
                window.removeFirst();
            }
            if (window.stream().anyMatch(w -> Math.abs(e.getValue() - w.getValue()) >= delta - 1e-6)) {
                count++;
                window.clear();
            }
            window.addLast(e);
        }
        return count;
    }

    private static int categoryChanges(String variable, NavigableMap<Long, Double> series, List<Category> catalog) {
        int count = 0;
        long lastMinute = 0;
        String last = null;
        for (var e : series.entrySet()) {
            String level = category(variable, e.getValue(), catalog);
            if (last != null && e.getKey() - lastMinute - 1 <= GAP_MINUTES && !last.equals(level)) {
                count++;
            }
            last = level;
            lastMinute = e.getKey();
        }
        return count;
    }

    /**
     * Resumen por día local de una variable. En el índice UV solo cuenta la ventana de 06:00 a 18:00, para que la noche no sea
     * «UV bajo». {@code expected} son los minutos transcurridos de la ventana esperada de cada día e {@code inWindow} dice si un
     * instante pertenece a ella.
     */
    static List<Day> days(String variable, NavigableMap<Long, Double> series, ZoneId zone, Map<LocalDate, Integer> expected,
                          Predicate<Instant> inWindow, Double threshold, Double jumpDelta, List<Category> catalog) {
        List<Day> out = new ArrayList<>();
        boolean uv = UV.equals(variable);
        group(series, m -> instantOf(m).atZone(zone).toLocalDate()).forEach((date, all) -> {
            NavigableMap<Long, Double> values = new TreeMap<>(all);
            if (uv) {
                values.keySet().removeIf(m -> !daylight(instantOf(m).atZone(zone)));
            }
            if (values.isEmpty() || !expected.containsKey(date)) {
                return;
            }
            Map.Entry<Long, Double> min = null;
            Map.Entry<Long, Double> max = null;
            double sum = 0;
            int covered = 0;
            Map<String, Integer> categories = new java.util.LinkedHashMap<>();
            for (var e : values.entrySet()) {
                min = min == null || e.getValue() < min.getValue() ? e : min;
                max = max == null || e.getValue() > max.getValue() ? e : max;
                sum += e.getValue();
                covered += inWindow.test(instantOf(e.getKey())) ? 1 : 0;
                String level = category(variable, e.getValue(), catalog);
                if (level != null) {
                    categories.merge(level, 1, Integer::sum);
                }
            }
            Integer minutesAbove = null;
            Integer longest = null;
            if (threshold != null) {
                List<Run> runs = runs(above(values, threshold));
                minutesAbove = runs.stream().mapToInt(Run::minutes).sum();
                longest = runs.stream().mapToInt(Run::minutes).max().orElse(0);
            }
            out.add(new Day(date, variable, values.size(), covered, expected.get(date), round(min.getValue()), instantOf(min.getKey()),
                    round(max.getValue()), instantOf(max.getKey()), round(sum / values.size()), minutesAbove, longest,
                    categories.isEmpty() ? null : categoryChanges(variable, values, catalog),
                    jumpDelta == null ? null : jumps(values, jumpDelta), uv ? round(sum * SED_PER_UVI_MINUTE) : null,
                    categories.entrySet().stream().map(c -> new CategoryTime(c.getKey(), c.getValue())).toList()));
        });
        return out;
    }

    static boolean daylight(ZonedDateTime local) {
        return local.getHour() >= UV_FROM_HOUR && local.getHour() < UV_TO_HOUR;
    }

    /** Episodios de una condición; {@code series} aporta el máximo y es nulo en las condiciones combinadas. */
    static List<Episode> episodes(String kind, NavigableMap<Long, Boolean> flags, NavigableMap<Long, Double> series,
                                  NavigableMap<Long, Integer> people) {
        return runs(flags).stream().map(r -> {
            Map.Entry<Long, Double> peak = series == null ? null
                    : series.subMap(r.first(), true, r.last(), true).entrySet().stream()
                            .reduce((a, b) -> b.getValue() > a.getValue() ? b : a).orElse(null);
            Integer peopleMax = people.subMap(r.first(), true, r.last(), true).values().stream().max(Integer::compare).orElse(null);
            return new Episode(kind, instantOf(r.first()), instantOf(r.last() + 1), r.minutes(),
                    peak == null ? null : round(peak.getValue()), peak == null ? null : instantOf(peak.getKey()), peopleMax);
        }).toList();
    }

    /** Ocupación mientras la condición está sobre el umbral, entre los minutos con personas y dato de la condición. */
    static Condition occupancy(String kind, NavigableMap<Long, Boolean> flags, NavigableMap<Long, Integer> people) {
        int occupied = 0;
        int high = 0;
        long sum = 0;
        int max = 0;
        for (var e : flags.entrySet()) {
            Integer n = people.get(e.getKey());
            if (n == null || n <= 0) {
                continue;
            }
            occupied++;
            if (e.getValue()) {
                high++;
                sum += n;
                max = Math.max(max, n);
            }
        }
        return new Condition(kind, occupied, high, high == 0 ? null : round((double) sum / high), high == 0 ? null : max);
    }

    private static <K extends Comparable<? super K>> NavigableMap<K, NavigableMap<Long, Double>> group(NavigableMap<Long, Double> series,
                                                                                               Function<Long, K> key) {
        NavigableMap<K, NavigableMap<Long, Double>> out = new TreeMap<>();
        series.forEach((m, v) -> out.computeIfAbsent(key.apply(m), k -> new TreeMap<>()).put(m, v));
        return out;
    }

    static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
