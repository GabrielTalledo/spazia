package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Rangos y granularidad de los reportes (RF-15, D-17): {@code [from, to)} en instantes ISO 8601 y granularidad automática por
 * minuto hasta 48 h, por hora hasta 31 días y por día después; una granularidad pedida más gruesa se respeta, una más fina no.
 */
public final class Ranges {

    /** Granularidad de lectura; el orden va de la más fina a la más gruesa. */
    public enum Granularity {
        MINUTE, HOUR, DAY;

        public String wire() {
            return name().toLowerCase();
        }
    }

    /** Rango validado; {@code issues} vacío si es válido. */
    public record Range(Instant from, Instant to, List<FieldIssue> issues) {

        public boolean valid() {
            return issues.isEmpty();
        }
    }

    private Ranges() {
    }

    /** Lee {@code from} y {@code to}; sin {@code to} usa {@code now}, sin {@code from}, {@code to - fallback}; rechaza tramos largos. */
    public static Range parse(String from, String to, Instant now, Duration fallback, Duration max) {
        List<FieldIssue> issues = new ArrayList<>();
        Instant end = instant(to, now, "to", issues);
        Instant start = instant(from, end.minus(fallback), "from", issues);
        if (issues.isEmpty() && !start.isBefore(end)) {
            issues.add(new FieldIssue("from", "El inicio debe ser anterior al fin."));
        } else if (issues.isEmpty() && Duration.between(start, end).compareTo(max) > 0) {
            issues.add(new FieldIssue("from", "El rango no puede superar " + max.toDays() + " días."));
        }
        return new Range(start, end, issues);
    }

    private static Instant instant(String text, Instant fallback, String field, List<FieldIssue> issues) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "Usa fecha y hora con formato ISO 8601, por ejemplo 2026-11-26T00:00:00Z."));
            return fallback;
        }
    }

    /** Granularidad pedida en texto; nulo si no se pidió; agrega un problema si no es válida. */
    public static Granularity granularity(String text, List<FieldIssue> issues) {
        if (text == null || text.isBlank()) {
            return null;
        }
        for (Granularity g : Granularity.values()) {
            if (g.wire().equals(text)) {
                return g;
            }
        }
        issues.add(new FieldIssue("granularity", "La resolución debe ser minute, hour o day."));
        return null;
    }

    /** Minuto hasta 48 h, hora hasta 31 días y día después; la pedida solo se respeta si es más gruesa que la automática. */
    public static Granularity choose(Instant from, Instant to, Granularity requested) {
        Duration span = Duration.between(from, to);
        Granularity auto = span.compareTo(Duration.ofHours(48)) <= 0 ? Granularity.MINUTE
                : span.compareTo(Duration.ofDays(31)) <= 0 ? Granularity.HOUR : Granularity.DAY;
        return requested != null && requested.compareTo(auto) > 0 ? requested : auto;
    }

    /** Días civiles locales que tocan {@code [from, to)}. */
    public static List<LocalDate> days(Instant from, Instant to, ZoneId zone) {
        List<LocalDate> out = new ArrayList<>();
        LocalDate last = to.minusNanos(1).atZone(zone).toLocalDate();
        for (LocalDate d = from.atZone(zone).toLocalDate(); !d.isAfter(last); d = d.plusDays(1)) {
            out.add(d);
        }
        return out;
    }
}
