package pe.edu.pucp.tesis.spazia.reporting.internal.alarms;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges;

/**
 * Cálculo puro del desempeño de alarmas (CAMBIO-019, RF-15; ANSI/ISA-18.2-2016 §16 y EEMUA 191): tasa, tiempos de atención,
 * reglas más frecuentes, intermitentes y abiertas mucho tiempo. Sin acceso a datos para poder probarlo con casos conocidos.
 */
final class AlarmStats {

    /** Abierta mucho tiempo: más de 24 h sin cerrarse. */
    static final Duration STANDING_AFTER = Duration.ofHours(24);
    /** Intermitente: al menos {@link #CHATTERING_OPENINGS} aperturas de la misma regla en esta ventana. */
    static final Duration CHATTERING_WINDOW = Duration.ofMinutes(1);
    static final int CHATTERING_OPENINGS = 3;
    private static final int TOP_RULES = 10;
    private static final int LISTED = 20;

    /** Condición de una regla tal como está configurada; la interfaz la escribe en palabras. */
    record Rule(UUID ruleId, String source, String variable, String operator, BigDecimal thresholdLow, BigDecimal thresholdHigh,
                String severity) {
    }

    /** Alerta registrada; {@code acknowledgedAt} y {@code closedAt} son nulos mientras no ocurran. */
    record Alarm(UUID alertId, Rule rule, Instant openedAt, Instant acknowledgedAt, Instant closedAt) {
    }

    record Day(LocalDate date, long count) {
    }

    record RuleCount(Rule rule, long count) {
    }

    /** Ventana con más aperturas de una regla intermitente. */
    record Chattering(Rule rule, int count, Instant windowStart) {
    }

    record Standing(UUID alertId, Rule rule, Instant openedAt) {
    }

    record Result(long total, double alarmsPerHour, Double meanSecondsToAck, Double meanSecondsToClose, long acknowledgedCount,
                  long closedCount, long standingCount, long chatteringCount, List<Day> daily, List<RuleCount> topRules,
                  List<Chattering> chattering, List<Standing> standing) {
    }

    private AlarmStats() {
    }

    /**
     * Las cifras del período cuentan las alertas abiertas en {@code [from, to)}; las abiertas mucho tiempo se juzgan al instante
     * {@code to} e incluyen las que se abrieron antes del período.
     */
    static Result compute(List<Alarm> alarms, Instant from, Instant to, ZoneId zone) {
        List<Alarm> period = alarms.stream().filter(a -> !a.openedAt().isBefore(from) && a.openedAt().isBefore(to))
                .sorted(Comparator.comparing(Alarm::openedAt)).toList();
        double hours = Duration.between(from, to).toMillis() / 3_600_000d;
        List<Duration> toAck = elapsed(period, Alarm::acknowledgedAt);
        List<Duration> toClose = elapsed(period, Alarm::closedAt);

        Map<LocalDate, Long> perDay = period.stream()
                .collect(Collectors.groupingBy(a -> a.openedAt().atZone(zone).toLocalDate(), Collectors.counting()));
        List<Day> daily = Ranges.days(from, to, zone).stream().map(d -> new Day(d, perDay.getOrDefault(d, 0L))).toList();

        Map<UUID, List<Alarm>> byRule = period.stream()
                .collect(Collectors.groupingBy(a -> a.rule().ruleId(), LinkedHashMap::new, Collectors.toList()));
        List<RuleCount> top = byRule.values().stream().map(list -> new RuleCount(list.get(0).rule(), list.size()))
                .sorted(Comparator.comparingLong(RuleCount::count).reversed()).limit(TOP_RULES).toList();
        List<Chattering> chattering = byRule.values().stream().map(AlarmStats::busiestWindow)
                .filter(c -> c.count() >= CHATTERING_OPENINGS)
                .sorted(Comparator.comparingInt(Chattering::count).reversed()).toList();

        List<Standing> standing = alarms.stream()
                .filter(a -> Duration.between(a.openedAt(), to).compareTo(STANDING_AFTER) > 0)
                .filter(a -> a.closedAt() == null || !a.closedAt().isBefore(to))
                .sorted(Comparator.comparing(Alarm::openedAt))
                .map(a -> new Standing(a.alertId(), a.rule(), a.openedAt())).toList();

        return new Result(period.size(), hours > 0 ? round(period.size() / hours) : 0, mean(toAck), mean(toClose), toAck.size(),
                toClose.size(), standing.size(), chattering.size(), daily, top,
                chattering.stream().limit(LISTED).toList(), standing.stream().limit(LISTED).toList());
    }

    /** Ventana de un minuto con más aperturas; {@code ordered} viene por instante de apertura. */
    private static Chattering busiestWindow(List<Alarm> ordered) {
        List<Instant> opened = new ArrayList<>(ordered.stream().map(Alarm::openedAt).toList());
        int best = 0;
        int bestStart = 0;
        for (int start = 0, end = 0; start < opened.size(); start++) {
            while (end < opened.size() && Duration.between(opened.get(start), opened.get(end)).compareTo(CHATTERING_WINDOW) <= 0) {
                end++;
            }
            if (end - start > best) {
                best = end - start;
                bestStart = start;
            }
        }
        return new Chattering(ordered.get(0).rule(), best, opened.get(bestStart));
    }

    private static List<Duration> elapsed(List<Alarm> alarms, Function<Alarm, Instant> until) {
        return alarms.stream().filter(a -> until.apply(a) != null)
                .map(a -> Duration.between(a.openedAt(), until.apply(a))).toList();
    }

    /** Media en segundos; nulo sin muestras para no inventar un cero (INV-03). */
    private static Double mean(List<Duration> values) {
        return values.isEmpty() ? null : round(values.stream().mapToLong(Duration::toMillis).average().orElseThrow() / 1000d);
    }

    private static double round(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
