package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies.Rule;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/**
 * Anomalías por reglas fijas y estadística robusta, sin modelos entrenados (SPEC-028 R1 y R2, FE-78, D-31, RF-24): valor imposible,
 * salto brusco y desvío de la mediana por hora de la semana con MAD. Los minutos seguidos que incumplen la misma regla forman un solo
 * episodio, descrito por su peor minuto; los episodios de reglas distintas que se solapan o se tocan se funden en uno, para no contar
 * dos veces un mismo pico. Prevalece el valor imposible y luego el desvío, que explica el pico con su referencia histórica; el salto
 * queda para los cambios sin historial que los explique (SPEC-028 R1 y R2). Umbrales del motor de F4 [SUPUESTO].
 */
final class AnomalyEngine {

    private static final int MIN_BASELINE_DAYS = 3;
    /** Cambio máximo creíble entre dos medias de minutos seguidos, y piso de la dispersión (MAD) por variable. */
    private static final Map<String, Double> MAX_STEP = Map.of("temperature", 3.0, "relative_humidity", 10.0, "uv_index", 3.0);
    private static final Map<String, Double> MIN_MAD = Map.of("temperature", 0.5, "relative_humidity", 2.0, "uv_index", 0.3);

    /** Episodio; {@code baselineDays} solo existe en la regla de la mediana. */
    record Episode(Rule rule, Instant start, Instant end, int minutes, double observed, double reference, double threshold,
                   Integer baselineDays) {
    }

    private record Hit(Instant ts, double observed, double reference, double threshold, Integer days, double distance) {
    }

    private record Usual(double median, double mad, int days) {
    }

    private AnomalyEngine() {
    }

    /**
     * Episodios de {@code series} desde {@code from}; los minutos anteriores de la serie solo sirven de «minuto anterior» al salto.
     */
    static List<Episode> detect(List<Minute> series, List<Minute> baseline, EnabledVariable variable, ZoneId zone, Instant from,
                                double robustThreshold) {
        Map<Integer, Usual> usual = usual(baseline, variable, zone);
        double step = MAX_STEP.getOrDefault(variable.code(), (variable.validMax() - variable.validMin()) * 0.1);
        double floor = MIN_MAD.getOrDefault(variable.code(), (variable.validMax() - variable.validMin()) * 0.01);
        List<Hit> impossible = new ArrayList<>();
        List<Hit> jumps = new ArrayList<>();
        List<Hit> deviations = new ArrayList<>();
        Minute previous = null;
        for (Minute m : series) {
            boolean counts = !m.ts().isBefore(from);
            if (m.min() < variable.validMin() || m.max() > variable.validMax()) {
                boolean low = m.min() < variable.validMin();
                double value = low ? m.min() : m.max();
                double limit = low ? variable.validMin() : variable.validMax();
                if (counts) {
                    impossible.add(new Hit(m.ts(), value, limit, limit, null, Math.abs(value - limit)));
                }
                continue;
            }
            if (counts && previous != null && Duration.between(previous.ts(), m.ts()).toMinutes() <= 1
                    && Math.abs(m.mean() - previous.mean()) > step) {
                jumps.add(new Hit(m.ts(), m.mean(), previous.mean(), step, null, Math.abs(m.mean() - previous.mean())));
            }
            previous = m;
            Usual u = usual.get(hourOfWeek(m.ts(), zone));
            if (counts && u != null) {
                double distance = Math.abs(m.mean() - u.median());
                if (0.6745 * distance / Math.max(u.mad(), floor) >= robustThreshold) {
                    deviations.add(new Hit(m.ts(), m.mean(), u.median(), robustThreshold, u.days(), distance));
                }
            }
        }
        List<Episode> out = new ArrayList<>(episodes(Rule.IMPOSSIBLE_VALUE, impossible));
        out.addAll(episodes(Rule.ABRUPT_JUMP, jumps));
        out.addAll(episodes(Rule.HOUR_OF_WEEK_DEVIATION, deviations));
        out.sort(Comparator.comparing(Episode::start));
        return merge(out);
    }

    /** Funde episodios ordenados por inicio que se solapan o están a un minuto; prevalece la regla de mayor prioridad. */
    private static List<Episode> merge(List<Episode> sorted) {
        List<Episode> out = new ArrayList<>();
        for (Episode e : sorted) {
            Episode last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last == null || Duration.between(last.end(), e.start()).toMinutes() > 1) {
                out.add(e);
                continue;
            }
            Episode kept = priority(e.rule()) < priority(last.rule()) ? e : last;
            Instant start = last.start();
            Instant end = e.end().isAfter(last.end()) ? e.end() : last.end();
            out.set(out.size() - 1, new Episode(kept.rule(), start, end, (int) Duration.between(start, end).toMinutes() + 1,
                    kept.observed(), kept.reference(), kept.threshold(), kept.baselineDays()));
        }
        return out;
    }

    private static List<Episode> episodes(Rule rule, List<Hit> hits) {
        List<Episode> out = new ArrayList<>();
        int first = 0;
        for (int i = 1; i <= hits.size(); i++) {
            if (i == hits.size() || Duration.between(hits.get(i - 1).ts(), hits.get(i).ts()).toMinutes() > 1) {
                Hit worst = hits.subList(first, i).stream().max(Comparator.comparingDouble(Hit::distance)).orElseThrow();
                Instant start = hits.get(first).ts();
                Instant end = hits.get(i - 1).ts();
                out.add(new Episode(rule, start, end, (int) Duration.between(start, end).toMinutes() + 1, worst.observed(),
                        worst.reference(), worst.threshold(), worst.days()));
                first = i;
            }
        }
        return out;
    }

    private static int priority(Rule rule) {
        return switch (rule) {
            case IMPOSSIBLE_VALUE -> 0;
            case HOUR_OF_WEEK_DEVIATION -> 1;
            case ABRUPT_JUMP -> 2;
        };
    }

    /** Mediana y MAD por hora de la semana; solo con historial de varios días distintos y sin valores imposibles. */
    private static Map<Integer, Usual> usual(List<Minute> baseline, EnabledVariable v, ZoneId zone) {
        Map<Integer, List<Minute>> bySlot = new HashMap<>();
        baseline.stream().filter(m -> m.min() >= v.validMin() && m.max() <= v.validMax())
                .forEach(m -> bySlot.computeIfAbsent(hourOfWeek(m.ts(), zone), k -> new ArrayList<>()).add(m));
        Map<Integer, Usual> out = new HashMap<>();
        bySlot.forEach((slot, minutes) -> {
            int days = (int) minutes.stream().map(m -> LocalDate.ofInstant(m.ts(), zone)).distinct().count();
            if (days >= MIN_BASELINE_DAYS) {
                double[] values = minutes.stream().mapToDouble(Minute::mean).sorted().toArray();
                double median = median(values);
                double mad = median(Arrays.stream(values).map(x -> Math.abs(x - median)).sorted().toArray());
                out.put(slot, new Usual(median, mad, days));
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
