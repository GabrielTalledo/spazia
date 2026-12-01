package pe.edu.pucp.tesis.spazia.reporting.internal.analysis;

import static pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisCalculator.HEAT;
import static pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisCalculator.HUMIDITY;
import static pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisCalculator.OCCUPANCY;
import static pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisCalculator.TEMPERATURE;
import static pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisCalculator.UV;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisThresholdService.Criterion;
import pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisThresholdService.Threshold;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reúne los datos por minuto del periodo (agregados en SQL desde {@code reading_minute} y {@code occupancy_count}) y aplica los
 * cálculos del análisis solo a las variables habilitadas del espacio (CAMBIO-022).
 */
@Service
class SpaceAnalysisService {

    record Variable(String code, String unit) {
    }

    record CalendarDay(LocalDate date, List<Integer> openHours) {
    }

    record Series(String variable, List<AnalysisCalculator.Point> points) {
    }

    record Analysis(ZoneId zone, String enclosure, Integer capacity, List<Variable> variables, List<Threshold> thresholds,
                    List<CalendarDay> calendar, List<Series> series, List<AnalysisCalculator.Day> days,
                    List<AnalysisCalculator.Episode> episodes, List<AnalysisCalculator.Condition> occupancyConditions) {
    }

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;
    private final AnalysisThresholdService thresholds;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    SpaceAnalysisService(JdbcClient jdbc, SpaceDirectory spaces, AnalysisThresholdService thresholds, Clock clock) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.thresholds = thresholds;
        this.clock = clock;
    }

    Analysis analyze(UUID spaceId, LocalDate from, LocalDate to) {
        ZoneId zone = spaces.timezone(spaceId);
        Instant now = clock.instant();
        Instant start = from.atStartOfDay(zone).toInstant();
        Instant end = to.plusDays(1).atStartOfDay(zone).toInstant();
        SpaceProfile profile = spaces.profile(spaceId).orElse(null);
        Map<String, EnabledVariable> enabled = spaces.enabledVariables(spaceId);

        Map<String, NavigableMap<Long, Double>> values = new LinkedHashMap<>();
        List<Variable> variables = new ArrayList<>();
        Map<Short, String> sensors = new LinkedHashMap<>();
        enabled.values().stream().filter(v -> spaces.isSensorVariable(v.code()))
                .sorted((a, b) -> Integer.compare(order(a.code()), order(b.code()))).forEach(v -> {
                    sensors.put(v.variableId(), v.code());
                    variables.add(new Variable(v.code(), spaces.variableUnit(v.variableId())));
                    values.put(v.code(), new TreeMap<>());
                });
        readings(spaceId, sensors, start, end, values);
        if (values.containsKey(TEMPERATURE) && values.containsKey(HUMIDITY)) {
            variables.add(new Variable(HEAT, "°C"));
            values.put(HEAT, AnalysisCalculator.heatIndex(values.get(TEMPERATURE), values.get(HUMIDITY)));
        }
        NavigableMap<Long, Integer> people = people(spaceId, start, end);
        if (enabled.containsKey(OCCUPANCY) || !people.isEmpty()) {
            variables.add(new Variable(OCCUPANCY, "people"));
            NavigableMap<Long, Double> series = new TreeMap<>();
            people.forEach((m, n) -> series.put(m, n.doubleValue()));
            values.put(OCCUPANCY, series);
        }

        // Ventanas esperadas por día: minutos ya transcurridos dentro del horario (o de 06 a 18 h para el UV).
        List<CalendarDay> calendar = new ArrayList<>();
        Map<LocalDate, Integer> open = new LinkedHashMap<>();
        Map<LocalDate, Integer> daylight = new LinkedHashMap<>();
        Predicate<Instant> isOpen = at -> profile != null && profile.openingHours().isOpen(at, zone);
        Predicate<Instant> isDaylight = at -> AnalysisCalculator.daylight(at.atZone(zone));
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            int openMinutes = 0;
            int daylightMinutes = 0;
            Instant next = date.plusDays(1).atStartOfDay(zone).toInstant();
            for (Instant at = date.atStartOfDay(zone).toInstant(); at.isBefore(next) && at.isBefore(now); at = at.plusSeconds(60)) {
                openMinutes += isOpen.test(at) ? 1 : 0;
                daylightMinutes += isDaylight.test(at) ? 1 : 0;
            }
            open.put(date, openMinutes);
            daylight.put(date, daylightMinutes);
            calendar.add(new CalendarDay(date, openHours(profile, date.getDayOfWeek())));
        }

        Map<Criterion, Threshold> limits = thresholds.thresholds(spaceId);
        Map<String, List<AnalysisCalculator.Category>> catalog = categories();
        List<Series> series = new ArrayList<>();
        List<AnalysisCalculator.Day> days = new ArrayList<>();
        values.forEach((code, s) -> {
            series.add(new Series(code, AnalysisCalculator.hourly(s, zone)));
            boolean uv = UV.equals(code);
            // La ocupación no tiene categorías ambientales: su catálogo es una proporción del aforo.
            days.addAll(AnalysisCalculator.days(code, s, zone, uv ? daylight : open, uv ? isDaylight : isOpen,
                    limit(limits, threshold(code)), limit(limits, jump(code)), OCCUPANCY.equals(code) ? null : catalog.get(code)));
        });

        Map<String, NavigableMap<Long, Boolean>> flags = new LinkedHashMap<>();
        Map<String, NavigableMap<Long, Double>> sources = new LinkedHashMap<>();
        for (String code : List.of(UV, TEMPERATURE, HEAT, HUMIDITY)) {
            NavigableMap<Long, Double> s = values.get(code);
            if (s != null) {
                Criterion c = threshold(code);
                flags.put(c.key, AnalysisCalculator.above(s, limits.get(c).value()));
                sources.put(c.key, s);
            }
        }
        List<AnalysisCalculator.Episode> episodes = new ArrayList<>();
        List<AnalysisCalculator.Condition> conditions = new ArrayList<>();
        flags.forEach((kind, f) -> {
            episodes.addAll(AnalysisCalculator.episodes(kind, f, sources.get(kind), people));
            if (values.containsKey(OCCUPANCY)) {
                conditions.add(AnalysisCalculator.occupancy(kind, f, people));
            }
        });
        combined(episodes, "uv_heat", flags.get("uv"), flags.get("heat_index"), people);
        combined(episodes, "heat_humidity", flags.get("heat_index"), flags.get("humidity"), people);
        episodes.sort((a, b) -> a.startsAt().compareTo(b.startsAt()));

        String enclosure = jdbc.sql("SELECT enclosure FROM space_weather_setting WHERE space_id = ?").param(spaceId)
                .query((rs, i) -> java.util.Optional.ofNullable(rs.getString(1))).optional().flatMap(o -> o).orElse(null);
        return new Analysis(zone, enclosure, profile == null || profile.capacity() <= 0 ? null : profile.capacity(), variables,
                List.copyOf(limits.values()), calendar, series, days, episodes, conditions);
    }

    private static void combined(List<AnalysisCalculator.Episode> episodes, String kind, NavigableMap<Long, Boolean> a,
                                 NavigableMap<Long, Boolean> b, NavigableMap<Long, Integer> people) {
        if (a != null && b != null) {
            episodes.addAll(AnalysisCalculator.episodes(kind, AnalysisCalculator.both(a, b), null, people));
        }
    }

    /** Un valor por minuto y variable: promedio de los nodos que informaron ese minuto. */
    private void readings(UUID spaceId, Map<Short, String> sensors, Instant from, Instant to,
                          Map<String, NavigableMap<Long, Double>> out) {
        if (sensors.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        SELECT variable_id, floor(extract(epoch FROM ts) / 60)::bigint AS m, avg(mean)
                          FROM reading_minute
                         WHERE space_id = :s AND variable_id IN (:v) AND ts >= :from AND ts < :to AND mean IS NOT NULL
                         GROUP BY variable_id, m""")
                .param("s", spaceId).param("v", sensors.keySet()).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query(rs -> {
                    out.get(sensors.get(rs.getShort(1))).put(rs.getLong(2), rs.getDouble(3));
                });
    }

    /** Personas por minuto: máximo por zona y suma de zonas; un minuto sin conteo válido no aparece. */
    private NavigableMap<Long, Integer> people(UUID spaceId, Instant from, Instant to) {
        NavigableMap<Long, Integer> out = new TreeMap<>();
        jdbc.sql("""
                        SELECT m, sum(c)::int FROM (
                            SELECT floor(extract(epoch FROM ts) / 60)::bigint AS m, max(count) AS c FROM occupancy_count
                             WHERE space_id = :s AND ts >= :from AND ts < :to AND count IS NOT NULL
                             GROUP BY 1, zone_id) z
                         GROUP BY m""")
                .param("s", spaceId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query(rs -> {
                    out.put(rs.getLong(1), rs.getInt(2));
                });
        return out;
    }

    private Map<String, List<AnalysisCalculator.Category>> categories() {
        Map<String, List<AnalysisCalculator.Category>> out = new LinkedHashMap<>();
        jdbc.sql("SELECT code, categories::text FROM variable_catalog").query(rs -> {
            List<AnalysisCalculator.Category> list = new ArrayList<>();
            json.readTree(rs.getString(2)).forEach(c -> list.add(
                    new AnalysisCalculator.Category(c.get("name").asString(), c.get("max").asDouble())));
            out.put(rs.getString(1), list);
        });
        return out;
    }

    private static List<Integer> openHours(SpaceProfile profile, DayOfWeek day) {
        if (profile == null) {
            return List.of();
        }
        var intervals = profile.openingHours().days().getOrDefault(day, List.of());
        return java.util.stream.IntStream.range(0, 24).filter(h -> {
            LocalTime from = LocalTime.of(h, 0);
            LocalTime to = h == 23 ? LocalTime.MAX : LocalTime.of(h + 1, 0);
            return intervals.stream().anyMatch(i -> i.from().isBefore(to) && i.to().isAfter(from));
        }).boxed().toList();
    }

    private static int order(String code) {
        int i = List.of(UV, TEMPERATURE, HUMIDITY).indexOf(code);
        return i < 0 ? 3 : i;
    }

    private static Double limit(Map<Criterion, Threshold> limits, Criterion c) {
        return c == null ? null : limits.get(c).value();
    }

    private static Criterion threshold(String code) {
        return switch (code) {
            case UV -> Criterion.UV;
            case TEMPERATURE -> Criterion.TEMPERATURE;
            case HEAT -> Criterion.HEAT_INDEX;
            case HUMIDITY -> Criterion.HUMIDITY;
            default -> null;
        };
    }

    private static Criterion jump(String code) {
        return switch (code) {
            case UV -> Criterion.JUMP_UV;
            case TEMPERATURE -> Criterion.JUMP_TEMPERATURE;
            case HUMIDITY -> Criterion.JUMP_HUMIDITY;
            default -> null;
        };
    }
}
