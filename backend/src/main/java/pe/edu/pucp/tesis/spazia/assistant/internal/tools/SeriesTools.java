package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/** Cálculos deterministas sobre series por minuto (T-08 a T-11 y T-18): el modelo nunca calcula cifras (FE-74, INV-09). */
final class SeriesTools {

    private SeriesTools() {
    }

    static Map<String, Object> summary(List<Minute> minutes) {
        double[] v = values(minutes);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mean", v.length == 0 ? null : round(mean(v)));
        m.put("min", v.length == 0 ? null : round(v[0]));
        m.put("max", v.length == 0 ? null : round(v[v.length - 1]));
        m.put("p50", percentile(v, 0.50));
        m.put("p90", percentile(v, 0.90));
        m.put("p95", percentile(v, 0.95));
        m.put("n", v.length);
        return m;
    }

    static List<Map<String, Object>> intervals(List<Minute> minutes, boolean above, double threshold, int minMinutes) {
        List<Map<String, Object>> out = new ArrayList<>();
        Instant start = null;
        Instant last = null;
        for (Minute m : minutes) {
            Double value = num(m.mean());
            boolean hit = value != null && (above ? value > threshold : value < threshold);
            boolean contiguous = last != null && Duration.between(last, m.ts()).toMinutes() <= 1;
            if (start != null && (!hit || !contiguous)) {
                close(out, start, last, minMinutes);
                start = null;
            }
            if (hit) {
                start = start == null ? m.ts() : start;
                last = m.ts();
            }
        }
        if (start != null) {
            close(out, start, last, minMinutes);
        }
        return out;
    }

    private static void close(List<Map<String, Object>> out, Instant start, Instant last, int minMinutes) {
        long length = Duration.between(start, last).toMinutes() + 1;
        if (length >= minMinutes && out.size() < 50) {
            out.add(Map.of("start", start.toString(), "end", last.plusSeconds(60).toString(), "duration_minutes", length));
        }
    }

    static List<Map<String, Object>> hourly(List<Minute> minutes, ZoneId zone, String dayType) {
        TreeMap<Integer, List<Minute>> byHour = new TreeMap<>();
        for (Minute m : minutes) {
            ZonedDateTime local = m.ts().atZone(zone);
            boolean weekend = local.getDayOfWeek().getValue() >= 6;
            if (!"all".equals(dayType) && weekend != "weekend".equals(dayType)) {
                continue;
            }
            byHour.computeIfAbsent(local.getHour(), h -> new ArrayList<>()).add(m);
        }
        return byHour.entrySet().stream().map(e -> {
            double[] v = values(e.getValue());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("hour", e.getKey());
            m.put("p10", percentile(v, 0.10));
            m.put("p50", percentile(v, 0.50));
            m.put("p90", percentile(v, 0.90));
            m.put("n", v.length);
            return m;
        }).toList();
    }

    /**
     * Serie agregada para graficar T-08 (SPEC-020 §2.1): media por hora o, si pasaría de 500 puntos, media por día civil de la zona
     * del espacio. Cada punto es {@code {ts, value}} con el inicio del intervalo.
     */
    static List<Map<String, Object>> timeline(List<Minute> minutes, ZoneId zone) {
        boolean daily = minutes.stream().map(m -> m.ts().getEpochSecond() / 3600).distinct().count() > 500;
        TreeMap<Instant, double[]> buckets = new TreeMap<>();
        for (Minute m : minutes) {
            ZonedDateTime local = m.ts().atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            Instant key = (daily ? local.truncatedTo(java.time.temporal.ChronoUnit.DAYS) : local).toInstant();
            double[] acc = buckets.computeIfAbsent(key, k -> new double[2]);
            acc[0] += m.mean();
            acc[1]++;
        }
        return buckets.entrySet().stream().map(e -> {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("ts", e.getKey().toString());
            p.put("value", round(e.getValue()[0] / e.getValue()[1]));
            return p;
        }).toList();
    }

    /** Mediana por día de la semana (1 = lunes) y hora local, para el mapa de calor de T-11 (SPEC-020 §2.1). */
    static List<Map<String, Object>> weekdayHourly(List<Minute> minutes, ZoneId zone, String dayType) {
        TreeMap<Integer, List<Minute>> cells = new TreeMap<>();
        for (Minute m : minutes) {
            ZonedDateTime local = m.ts().atZone(zone);
            int weekday = local.getDayOfWeek().getValue();
            if (!"all".equals(dayType) && weekday >= 6 != "weekend".equals(dayType)) {
                continue;
            }
            cells.computeIfAbsent(weekday * 100 + local.getHour(), k -> new ArrayList<>()).add(m);
        }
        return cells.entrySet().stream().map(e -> {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("weekday", e.getKey() / 100);
            c.put("hour", e.getKey() % 100);
            c.put("p50", percentile(values(e.getValue()), 0.50));
            return c;
        }).toList();
    }

    /** Correlación de Spearman sobre los minutos comunes; exploratoria. */
    static Map<String, Object> spearman(List<Minute> x, List<Minute> y) {
        Map<Instant, Double> other = new HashMap<>();
        y.forEach(m -> {
            if (num(m.mean()) != null) {
                other.put(m.ts(), num(m.mean()));
            }
        });
        List<double[]> pairs = x.stream().filter(m -> num(m.mean()) != null && other.containsKey(m.ts()))
                .map(m -> new double[] {num(m.mean()), other.get(m.ts())}).toList();
        int n = pairs.size();
        Double rho = null;
        Double p = null;
        if (n >= 3) {
            rho = pearson(ranks(pairs.stream().mapToDouble(a -> a[0]).toArray()), ranks(pairs.stream().mapToDouble(a -> a[1]).toArray()));
            if (rho != null) {
                // Aproximación normal de Fisher para el valor p bilateral.
                double z = Math.abs(0.5 * Math.log((1 + Math.min(rho, 0.999999)) / (1 - Math.max(rho, -0.999999))))
                        * Math.sqrt(Math.max(n - 3, 0) / 1.06);
                p = Math.min(1.0, erfc(z / Math.sqrt(2)));
                rho = round(rho);
                p = Math.round(p * 10000) / 10000.0;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("method", "spearman");
        out.put("rho", rho);
        out.put("p_value", p);
        out.put("n", n);
        out.put("exploratory", true);
        return out;
    }

    private static double[] ranks(double[] v) {
        Integer[] order = new Integer[v.length];
        for (int i = 0; i < v.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(v[a], v[b]));
        double[] rank = new double[v.length];
        for (int i = 0; i < v.length;) {
            int j = i;
            while (j + 1 < v.length && v[order[j + 1]] == v[order[i]]) {
                j++;
            }
            for (int k = i; k <= j; k++) {
                rank[order[k]] = (i + j) / 2.0 + 1;
            }
            i = j + 1;
        }
        return rank;
    }

    private static Double pearson(double[] a, double[] b) {
        double ma = mean(a);
        double mb = mean(b);
        double num = 0;
        double da = 0;
        double db = 0;
        for (int i = 0; i < a.length; i++) {
            num += (a[i] - ma) * (b[i] - mb);
            da += (a[i] - ma) * (a[i] - ma);
            db += (b[i] - mb) * (b[i] - mb);
        }
        return da == 0 || db == 0 ? null : num / Math.sqrt(da * db);
    }

    private static double erfc(double x) {
        double t = 1 / (1 + 0.5 * x);
        return t * Math.exp(-x * x - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 + t * (-0.18628806
                + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))));
    }

    static double[] values(List<Minute> minutes) {
        return minutes.stream().map(m -> num(m.mean())).filter(d -> d != null).mapToDouble(Double::doubleValue).sorted().toArray();
    }

    private static Double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }

    static double mean(double[] v) {
        double sum = 0;
        for (double d : v) {
            sum += d;
        }
        return sum / v.length;
    }

    static Double percentile(double[] sorted, double q) {
        if (sorted.length == 0) {
            return null;
        }
        double pos = q * (sorted.length - 1);
        int low = (int) Math.floor(pos);
        int high = (int) Math.ceil(pos);
        return round(sorted[low] + (sorted[high] - sorted[low]) * (pos - low));
    }

    static double round(double d) {
        return Math.round(d * 100) / 100.0;
    }
}
