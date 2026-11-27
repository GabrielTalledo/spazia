package pe.edu.pucp.tesis.spazia.reporting.internal.patterns;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorSources;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges.Granularity;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Stats;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Patrones por variable (IND-04, IND-05, FE-76): perfil horario, mapa día × hora, día de semana y semana con percentiles 10, 50 y 90.
 * Exige un mínimo de días con dato para no presentar como patrón lo que es ruido; si no se alcanza, las celdas salen igual y
 * {@code sufficient} es falso para que la interfaz lo advierta. Una celda sin muestras tiene percentiles nulos (INV-03).
 */
@Service
public class PatternService {

    /** Tipos de patrón del contrato. */
    public enum Kind { HOURLY_PROFILE, DAY_HOUR, WEEKDAY, WEEK }

    /** Celda del patrón; los campos de posición que no aplican al tipo son nulos. */
    public record Cell(Integer weekday, Integer hour, LocalDate weekStart, Double p10, Double p50, Double p90, int n) {
    }

    public record Pattern(Kind kind, Granularity granularity, int daysWithData, int minDays, List<Cell> cells) {

        public boolean sufficient() {
            return daysWithData >= minDays;
        }
    }

    record Sample(Instant ts, double value) {
    }

    private final JdbcClient jdbc;
    private final ReadingsView readings;

    PatternService(JdbcClient jdbc, ReadingsView readings) {
        this.jdbc = jdbc;
        this.readings = readings;
    }

    /** Días mínimos con dato por tipo [SUPUESTO: una semana para el perfil y cuatro para el mapa día × hora]. */
    public static int minDays(Kind kind) {
        return switch (kind) {
            case HOURLY_PROFILE -> 7;
            case DAY_HOUR -> 28;
            case WEEKDAY -> 14;
            case WEEK -> 21;
        };
    }

    /** Granularidad efectiva: la automática del rango; los tipos por hora no bajan a día porque perderían la hora. */
    public static Granularity effective(Kind kind, Instant from, Instant to, Granularity requested) {
        Granularity g = Ranges.choose(from, to, requested);
        boolean byHour = kind == Kind.HOURLY_PROFILE || kind == Kind.DAY_HOUR;
        return byHour && g == Granularity.DAY ? Granularity.HOUR : g;
    }

    public Pattern pattern(UUID space, EnabledVariable variable, ZoneId zone, Kind kind, Instant from, Instant to,
                           Granularity requested) {
        Granularity g = effective(kind, from, to, requested);
        List<Sample> samples = IndicatorSources.OCCUPANCY.equals(variable.code())
                ? occupancy(space, g, from, to) : environment(space, variable, g, from, to);
        return build(kind, g, zone, samples);
    }

    /** Agrupa las muestras en celdas; público para probar el cálculo sin base de datos. */
    static Pattern build(Kind kind, Granularity g, ZoneId zone, List<Sample> samples) {
        Map<Object, List<Double>> groups = new TreeMap<>();
        Set<LocalDate> days = new HashSet<>();
        for (Sample s : samples) {
            ZonedDateTime local = s.ts().atZone(zone);
            days.add(local.toLocalDate());
            groups.computeIfAbsent(key(kind, local), k -> new ArrayList<>()).add(s.value());
        }
        List<Cell> cells = new ArrayList<>();
        for (Object k : keys(kind, groups)) {
            List<Double> v = groups.getOrDefault(k, List.of());
            cells.add(cell(kind, k, v));
        }
        return new Pattern(kind, g, days.size(), minDays(kind), cells.size() > 500 ? cells.subList(cells.size() - 500, cells.size()) : cells);
    }

    private static Object key(Kind kind, ZonedDateTime t) {
        return switch (kind) {
            case HOURLY_PROFILE -> t.getHour();
            case DAY_HOUR -> t.getDayOfWeek().getValue() * 100 + t.getHour();
            case WEEKDAY -> t.getDayOfWeek().getValue();
            case WEEK -> t.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        };
    }

    private static List<Object> keys(Kind kind, Map<Object, List<Double>> groups) {
        List<Object> out = new ArrayList<>();
        switch (kind) {
            case HOURLY_PROFILE -> { for (int h = 0; h < 24; h++) out.add(h); }
            case DAY_HOUR -> { for (int d = 1; d <= 7; d++) for (int h = 0; h < 24; h++) out.add(d * 100 + h); }
            case WEEKDAY -> { for (int d = 1; d <= 7; d++) out.add(d); }
            case WEEK -> out.addAll(groups.keySet());
        }
        return out;
    }

    private static Cell cell(Kind kind, Object k, List<Double> v) {
        Double p10 = Stats.percentile(v, 0.10);
        Double p50 = Stats.percentile(v, 0.50);
        Double p90 = Stats.percentile(v, 0.90);
        return switch (kind) {
            case HOURLY_PROFILE -> new Cell(null, (Integer) k, null, p10, p50, p90, v.size());
            case DAY_HOUR -> new Cell((Integer) k / 100, (Integer) k % 100, null, p10, p50, p90, v.size());
            case WEEKDAY -> new Cell((Integer) k, null, null, p10, p50, p90, v.size());
            case WEEK -> new Cell(null, null, (LocalDate) k, p10, p50, p90, v.size());
        };
    }

    private List<Sample> environment(UUID space, EnabledVariable variable, Granularity g, Instant from, Instant to) {
        if (g == Granularity.MINUTE) {
            return readings.minutes(space, variable.code(), from, to).stream().map(m -> new Sample(m.ts(), m.mean())).toList();
        }
        String sql = g == Granularity.HOUR
                ? "SELECT hour, mean FROM reading_hour WHERE space_id = ? AND variable_id = ? AND hour >= ? AND hour < ? AND n > 0"
                : "SELECT day, mean FROM reading_day WHERE space_id = ? AND variable_id = ? AND day >= ?::date AND day < ?::date AND n > 0";
        return jdbc.sql(sql).param(space).param(variable.variableId()).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .query((rs, i) -> new Sample(g == Granularity.HOUR ? IndicatorSources.instant(rs, 1)
                        : rs.getObject(1, LocalDate.class).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().plusSeconds(43200),
                        rs.getFloat(2)))
                .list();
    }

    /** Personas del espacio: suma de zonas por minuto, hora o día (las zonas cubren el espacio sin solaparse, D-03). */
    private List<Sample> occupancy(UUID space, Granularity g, Instant from, Instant to) {
        if (g == Granularity.MINUTE) {
            return IndicatorSources.occupancyMinutes(jdbc, space, from, to).entrySet().stream()
                    .map(e -> new Sample(e.getKey(), e.getValue().total())).toList();
        }
        String sql = g == Granularity.HOUR
                ? "SELECT hour, SUM(mean) FROM occupancy_hour WHERE space_id = ? AND hour >= ? AND hour < ? AND mean IS NOT NULL GROUP BY hour"
                : "SELECT day, SUM(mean) FROM occupancy_day WHERE space_id = ? AND day >= ?::date AND day < ?::date AND mean IS NOT NULL GROUP BY day";
        return jdbc.sql(sql).param(space).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .query((rs, i) -> new Sample(g == Granularity.HOUR ? IndicatorSources.instant(rs, 1)
                        : rs.getObject(1, LocalDate.class).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().plusSeconds(43200),
                        rs.getDouble(2)))
                .list();
    }

    static Map<String, Kind> wireKinds() {
        Map<String, Kind> m = new LinkedHashMap<>();
        for (Kind k : Kind.values()) {
            m.put(k.name().toLowerCase(), k);
        }
        return m;
    }
}
