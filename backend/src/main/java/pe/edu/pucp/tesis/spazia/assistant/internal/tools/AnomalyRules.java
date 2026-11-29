package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/**
 * T-17: anomalías por reglas y estadística robusta, sin modelos entrenados, cada una con su regla y su valor de referencia (FE-78,
 * D-31, RF-24). Los minutos seguidos que incumplen la misma regla forman un solo episodio. Umbrales [SUPUESTO].
 */
final class AnomalyRules {

    static final String IMPOSSIBLE = "Valor imposible";
    static final String JUMP = "Salto brusco";
    static final String DEVIATION = "Lejos de la mediana de esa hora";

    /** Días previos al periodo con que se calcula lo habitual de cada hora de la semana. */
    static final int BASELINE_DAYS = 28;
    private static final int MIN_BASELINE_DAYS = 3;
    private static final int MAX_EPISODES = 50;
    /** Puntaje z robusto (0,6745 · desvío / MAD) a partir del cual un minuto es atípico. */
    private static final double ROBUST_Z = 3.5;
    /** Cambio máximo creíble entre dos medias de minutos seguidos, y piso de la dispersión (MAD) por variable. */
    private static final Map<String, Double> MAX_STEP = Map.of("temperature", 3.0, "relative_humidity", 10.0, "uv_index", 3.0);
    private static final Map<String, Double> MIN_MAD = Map.of("temperature", 0.5, "relative_humidity", 2.0, "uv_index", 0.3);
    private static final Locale ES = Locale.forLanguageTag("es-PE");

    record Variable(String code, String unit, double validMin, double validMax) {
    }

    /** {@code total} cuenta todos los episodios; {@code items} conserva los más recientes. */
    record Report(List<Map<String, Object>> items, int total, boolean compared) {
    }

    private record Hit(Instant ts, double value, double reference, double distance) {
    }

    private record Episode(Instant start, long minutes, String rule, Hit worst) {
    }

    private record Usual(double median, double mad, int days) {
    }

    private AnomalyRules() {
    }

    static Report find(List<Minute> series, List<Minute> baseline, Variable variable, ZoneId zone) {
        Map<Integer, Usual> usual = usual(baseline, variable, zone);
        double step = MAX_STEP.getOrDefault(variable.code(), (variable.validMax() - variable.validMin()) * 0.1);
        double floor = MIN_MAD.getOrDefault(variable.code(), (variable.validMax() - variable.validMin()) * 0.01);
        List<Hit> impossible = new ArrayList<>();
        List<Hit> jumps = new ArrayList<>();
        List<Hit> deviations = new ArrayList<>();
        Minute previous = null;
        boolean compared = false;
        for (Minute m : series) {
            if (m.min() < variable.validMin() || m.max() > variable.validMax()) {
                boolean low = m.min() < variable.validMin();
                double value = low ? m.min() : m.max();
                double limit = low ? variable.validMin() : variable.validMax();
                impossible.add(new Hit(m.ts(), value, limit, Math.abs(value - limit)));
                continue;
            }
            if (previous != null && Duration.between(previous.ts(), m.ts()).toMinutes() <= 1
                    && Math.abs(m.mean() - previous.mean()) > step) {
                jumps.add(new Hit(m.ts(), m.mean(), previous.mean(), Math.abs(m.mean() - previous.mean())));
            }
            previous = m;
            Usual u = usual.get(hourOfWeek(m.ts(), zone));
            if (u != null) {
                compared = true;
                double distance = Math.abs(m.mean() - u.median());
                if (0.6745 * distance / Math.max(u.mad(), floor) > ROBUST_Z) {
                    deviations.add(new Hit(m.ts(), m.mean(), u.median(), distance));
                }
            }
        }
        String unit = variable.unit() == null ? "" : " " + variable.unit();
        List<Episode> episodes = new ArrayList<>(episodes(IMPOSSIBLE, impossible));
        episodes.addAll(episodes(JUMP, jumps));
        episodes.addAll(episodes(DEVIATION, deviations));
        episodes.sort(Comparator.comparing(Episode::start));
        List<Map<String, Object>> items = episodes.stream().skip(Math.max(0, episodes.size() - MAX_EPISODES))
                .map(e -> view(e, explain(e, variable, unit, step, usual, zone))).toList();
        return new Report(items, episodes.size(), compared);
    }

    private static Map<String, Object> view(Episode e, String explanation) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("ts", e.start().toString());
        m.put("value", SeriesTools.round(e.worst().value()));
        m.put("reference", SeriesTools.round(e.worst().reference()));
        m.put("rule", e.rule());
        m.put("explanation", explanation);
        return m;
    }

    private static String explain(Episode e, Variable v, String unit, double step, Map<Integer, Usual> usual, ZoneId zone) {
        String reference = number(e.worst().reference()) + unit;
        String text = switch (e.rule()) {
            case IMPOSSIBLE -> "Fuera del rango que la variable puede medir (" + number(v.validMin()) + " a " + number(v.validMax()) + unit
                    + ").";
            case JUMP -> "Cambió " + number(e.worst().distance()) + unit + " en un minuto desde " + reference + "; la regla admite hasta "
                    + number(step) + unit + ".";
            default -> {
                ZonedDateTime local = e.worst().ts().atZone(zone);
                yield "La mediana habitual de los " + plural(local.getDayOfWeek().getDisplayName(TextStyle.FULL, ES)) + " a las "
                        + local.getHour() + " h es " + reference + " (" + usual.get(hourOfWeek(e.worst().ts(), zone)).days()
                        + " días previos).";
            }
        };
        return e.minutes() > 1 ? text + " Duró " + e.minutes() + " minutos." : text;
    }

    /** En español solo sábado y domingo cambian en plural. */
    private static String plural(String day) {
        return day.endsWith("s") ? day : day + "s";
    }

    private static String number(double d) {
        return java.math.BigDecimal.valueOf(SeriesTools.round(d)).stripTrailingZeros().toPlainString();
    }

    private static List<Episode> episodes(String rule, List<Hit> hits) {
        List<Episode> out = new ArrayList<>();
        int from = 0;
        for (int i = 1; i <= hits.size(); i++) {
            if (i == hits.size() || Duration.between(hits.get(i - 1).ts(), hits.get(i).ts()).toMinutes() > 1) {
                Hit worst = hits.subList(from, i).stream().max(Comparator.comparingDouble(Hit::distance)).orElseThrow();
                long minutes = Duration.between(hits.get(from).ts(), hits.get(i - 1).ts()).toMinutes() + 1;
                out.add(new Episode(hits.get(from).ts(), minutes, rule, worst));
                from = i;
            }
        }
        return out;
    }

    /** Mediana y MAD por hora de la semana; solo con historial de varios días distintos. */
    private static Map<Integer, Usual> usual(List<Minute> baseline, Variable v, ZoneId zone) {
        Function<Minute, Integer> slot = m -> hourOfWeek(m.ts(), zone);
        Map<Integer, List<Minute>> bySlot = new HashMap<>();
        baseline.stream().filter(m -> m.min() >= v.validMin() && m.max() <= v.validMax())
                .forEach(m -> bySlot.computeIfAbsent(slot.apply(m), k -> new ArrayList<>()).add(m));
        Map<Integer, Usual> out = new HashMap<>();
        bySlot.forEach((key, minutes) -> {
            int days = (int) minutes.stream().map(m -> LocalDate.ofInstant(m.ts(), zone)).distinct().count();
            if (days >= MIN_BASELINE_DAYS) {
                double[] values = SeriesTools.values(minutes);
                double median = median(values);
                double mad = median(java.util.Arrays.stream(values).map(x -> Math.abs(x - median)).sorted().toArray());
                out.put(key, new Usual(median, mad, days));
            }
        });
        return out;
    }

    private static double median(double[] sorted) {
        int n = sorted.length;
        return (sorted[(n - 1) / 2] + sorted[n / 2]) / 2;
    }

    private static int hourOfWeek(Instant ts, ZoneId zone) {
        ZonedDateTime local = ts.atZone(zone);
        return (local.getDayOfWeek().getValue() - 1) * 24 + local.getHour();
    }
}
