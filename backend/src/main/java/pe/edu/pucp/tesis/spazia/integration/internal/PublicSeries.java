package pe.edu.pucp.tesis.spazia.integration.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Armado de las series públicas (SPEC-022 R4; INV-03): un punto por hora o por día local del espacio dentro del rango, y los huecos
 * sin datos van con valores nulos y {@code n = 0}, nunca con cero inventado.
 */
public final class PublicSeries {

    public record Range(Instant from, Instant to) {

        static Range parse(String from, String to) {
            try {
                Instant f = from == null ? null : Instant.parse(from);
                Instant t = to == null ? null : Instant.parse(to);
                return f == null || t == null || !f.isBefore(t) ? null : new Range(f, t);
            } catch (DateTimeParseException e) {
                return null;
            }
        }

        Duration span() {
            return Duration.between(from, to);
        }

        LocalDate fromDay(ZoneId zone) {
            return from.atZone(zone).toLocalDate();
        }

        /** Primer día local que ya no entra en el rango. */
        LocalDate toDay(ZoneId zone) {
            ZonedDateTime end = to.atZone(zone);
            LocalDate day = end.toLocalDate();
            return end.equals(day.atStartOfDay(zone)) ? day : day.plusDays(1);
        }
    }

    public record Bucket(Instant ts, Double mean, Double min, Double max, int n) {
    }

    private PublicSeries() {
    }

    public static List<Bucket> hourly(List<PublicReadModel.Point> rows) {
        return rows.stream().map(p -> new Bucket(p.ts(), p.mean(), p.min(), p.max(), p.n())).toList();
    }

    static List<Bucket> daily(List<PublicReadModel.DayRow> rows, ZoneId zone) {
        return rows.stream().map(d -> new Bucket(d.day().atStartOfDay(zone).toInstant(), d.mean(), d.min(), d.max(), d.n()))
                .toList();
    }

    static long count(Range range, String step, ZoneId zone) {
        return "hour".equals(step)
                ? ChronoUnit.HOURS.between(range.from().truncatedTo(ChronoUnit.HOURS), range.to().minusNanos(1)) + 1
                : ChronoUnit.DAYS.between(range.fromDay(zone), range.toDay(zone));
    }

    /** Un punto por paso; con {@code readings} incluye mínimo y máximo reales, si no, el máximo entero del aforo. */
    public static List<Map<String, Object>> fill(List<Bucket> rows, Range range, String step, ZoneId zone, boolean readings) {
        Map<Instant, Bucket> byTs = new HashMap<>();
        rows.forEach(b -> byTs.put(b.ts(), b));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Instant ts : steps(range, step, zone)) {
            Bucket b = byTs.get(ts);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ts", ts.toString());
            m.put("mean", b == null ? null : b.mean());
            if (readings) {
                m.put("min", b == null ? null : b.min());
                m.put("max", b == null ? null : b.max());
            } else {
                m.put("max", b == null || b.max() == null ? null : (int) Math.round(b.max()));
            }
            m.put("n", b == null ? 0 : b.n());
            out.add(m);
        }
        return out;
    }

    private static List<Instant> steps(Range range, String step, ZoneId zone) {
        List<Instant> out = new ArrayList<>();
        if ("hour".equals(step)) {
            for (Instant t = range.from().truncatedTo(ChronoUnit.HOURS); t.isBefore(range.to()); t = t.plus(Duration.ofHours(1))) {
                out.add(t);
            }
        } else {
            for (LocalDate d = range.fromDay(zone); d.isBefore(range.toDay(zone)); d = d.plusDays(1)) {
                out.add(d.atStartOfDay(zone).toInstant());
            }
        }
        return out;
    }
}
