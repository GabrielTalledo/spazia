package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorService;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Hechos deterministas del parte diario de un espacio (SPEC-021 R13, RF-28): lo de ayer y lo previsto para hoy. Un dato ausente queda
 * sin valor y marca el parte como parcial; nunca se inventa.
 */
@Component
class DailyOpsFacts {

    private static final Duration NODE_SILENT = Duration.ofMinutes(15);
    private static final Map<String, String> SEVERITY = Map.of("high", "alta", "medium", "media", "low", "baja");

    /** Un hecho: cifra con unidad, o texto; ambos nulos si no hay dato. */
    record Item(String label, BigDecimal value, String unit, String text) {
    }

    record Section(String section, String label, List<Item> facts) {
    }

    private final JdbcClient jdbc;
    private final IndicatorService indicators;
    private final SpaceDirectory spaces;
    private final ObjectProvider<ExpectedConditionSource> expected;

    DailyOpsFacts(JdbcClient jdbc, IndicatorService indicators, SpaceDirectory spaces, ObjectProvider<ExpectedConditionSource> expected) {
        this.jdbc = jdbc;
        this.indicators = indicators;
        this.spaces = spaces;
        this.expected = expected;
    }

    List<Section> sections(UUID space, LocalDate date, Instant now) {
        ZoneId zone = spaces.timezone(space);
        Instant yesterday = date.minusDays(1).atStartOfDay(zone).toInstant();
        Instant today = date.atStartOfDay(zone).toInstant();
        Instant tomorrow = date.plusDays(1).atStartOfDay(zone).toInstant();
        return List.of(new Section("yesterday", "Ayer", past(space, yesterday, today)),
                new Section("today", "Hoy", ahead(space, date, today, tomorrow, zone, now)));
    }

    private List<Item> past(UUID space, Instant from, Instant to) {
        Map<String, Double> day = indicators.daily(space, from, to, List.of("IND-06", "IND-09", "IND-22")).stream()
                .filter(v -> v.value() != null && v.day().equals(from.atZone(spaces.timezone(space)).toLocalDate()))
                .collect(Collectors.toMap(IndicatorService.DayValue::code, IndicatorService.DayValue::value, (a, b) -> a));
        List<Item> out = new ArrayList<>();
        out.add(number("Ocupación media", day.get("IND-06"), "personas"));
        Double peak = day.get("IND-09");
        out.add(new Item("Hora pico", null, null, peak == null ? null : String.format("%02d:00", peak.intValue())));
        out.add(count("Reservas", "SELECT count(*) FROM reservation WHERE space_id = ? AND starts_at >= ? AND starts_at < ? "
                + "AND status <> 'cancelled'", space, from, to));
        out.add(count("Inasistencias", "SELECT count(*) FROM reservation WHERE space_id = ? AND starts_at >= ? AND starts_at < ? "
                + "AND status = 'no_show'", space, from, to));
        Map<String, Integer> alerts = new LinkedHashMap<>();
        jdbc.sql("SELECT severity, count(*) FROM alert WHERE space_id = ? AND opened_at >= ? AND opened_at < ? GROUP BY severity")
                .params(space, utc(from), utc(to)).query((rs, i) -> alerts.put(rs.getString(1), rs.getInt(2))).list();
        for (String severity : List.of("high", "medium", "low")) {
            out.add(number("Alertas de severidad " + SEVERITY.get(severity), alerts.getOrDefault(severity, 0).doubleValue(), null));
        }
        out.add(number("Datos recibidos", day.get("IND-22"), "%"));
        return out;
    }

    private List<Item> ahead(UUID space, LocalDate date, Instant from, Instant to, ZoneId zone, Instant now) {
        List<Item> out = new ArrayList<>();
        out.add(count("Reservas previstas", "SELECT count(*) FROM reservation WHERE space_id = ? AND starts_at >= ? AND starts_at < ? "
                + "AND status = 'confirmed'", space, from, to));
        ExpectedConditionSource source = expected.getIfAvailable();
        var noon = date.atTime(12, 0).atZone(zone).toInstant();
        String level = source == null ? null : source.expected(space, noon, noon.plus(Duration.ofHours(1))).level();
        out.add(new Item("Condición esperada al mediodía", null, null, level == null ? null : condition(level)));
        out.add(count("Cierres y mantenimientos", "SELECT count(*) FROM calendar_slot WHERE space_id = ? AND status = 'active' "
                + "AND kind <> 'reservation' AND slot && tstzrange(?, ?, '[)')", space, from, to));
        int[] nodes = jdbc.sql("""
                        SELECT count(*), count(*) FILTER (WHERE n.last_seen_at IS NULL OR n.last_seen_at < ?)
                          FROM node_assignment a JOIN node n ON n.node_id = a.node_id
                         WHERE a.space_id = ? AND a.valid @> ? AND n.status <> 'retired'
                        """)
                .params(utc(now.minus(NODE_SILENT)), space, utc(now))
                .query((rs, i) -> new int[] {rs.getInt(1), rs.getInt(2)}).single();
        out.add(number("Nodos instalados", (double) nodes[0], null));
        out.add(number("Nodos sin conexión", (double) nodes[1], null));
        return out;
    }

    private static String condition(String level) {
        return switch (level) {
            case "low" -> "ocupación baja";
            case "medium" -> "ocupación media";
            case "high" -> "ocupación alta";
            default -> level;
        };
    }

    private Item count(String label, String sql, UUID space, Instant from, Instant to) {
        return number(label, jdbc.sql(sql).params(space, utc(from), utc(to)).query(Integer.class).single().doubleValue(), null);
    }

    private static Item number(String label, Double value, String unit) {
        BigDecimal v = value == null ? null
                : BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return new Item(label, v == null ? null : new BigDecimal(v.toPlainString()), unit, null);
    }

    private static java.time.OffsetDateTime utc(Instant at) {
        return at.atOffset(ZoneOffset.UTC);
    }
}
