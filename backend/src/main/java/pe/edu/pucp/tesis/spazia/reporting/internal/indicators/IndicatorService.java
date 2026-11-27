package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Valores diarios del catálogo IND (RF-15, FE-46, AP-05): lee {@code indicator_day} y calcula lo que falta. Un día se guarda solo
 * cuando cerró y pasaron 24 h (el dato tardío del nodo llega hasta 24 h después, RNF-08) y mientras sus minutos siguen retenidos
 * (90 días); hoy y los días aún abiertos a datos tardíos se calculan en vivo sin guardarse. Sin dato el valor es nulo (INV-03).
 */
@Service
public class IndicatorService {

    /** Valor de un indicador en un día local del espacio. */
    public record DayValue(String code, LocalDate day, Double value, double completeness) {
    }

    static final int RETENTION_DAYS = 90;

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;
    private final IndicatorSources sources;
    private final Clock clock;

    IndicatorService(JdbcClient jdbc, SpaceDirectory spaces, IndicatorSources sources, Clock clock) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.sources = sources;
        this.clock = clock;
    }

    /** Valores de {@code codes} por día local que toca {@code [from, to)}, sin días futuros, ordenados por código y día. */
    public List<DayValue> daily(UUID space, Instant from, Instant to, Collection<String> codes) {
        SpaceProfile profile = spaces.profile(space).orElseThrow();
        Instant now = clock.instant();
        List<LocalDate> days = Ranges.days(from, to, profile.timezone()).stream()
                .filter(d -> d.atStartOfDay(profile.timezone()).toInstant().isBefore(now)).toList();
        if (days.isEmpty() || codes.isEmpty()) {
            return List.of();
        }
        Map<LocalDate, Map<String, DayValue>> stored = stored(space, days.get(0), days.get(days.size() - 1));
        List<DayValue> out = new ArrayList<>();
        for (LocalDate day : days) {
            Map<String, DayValue> values = stored.get(day);
            if (values == null || !values.keySet().containsAll(IndicatorCatalog.dailyCodes())) {
                values = computeDay(space, profile, day, now, false);
            }
            for (String code : codes) {
                DayValue v = values.get(code);
                out.add(v != null ? v : new DayValue(code, day, null, 0));
            }
        }
        out.sort(java.util.Comparator.comparing(DayValue::code).thenComparing(DayValue::day));
        return out;
    }

    /** Último valor no nulo de los últimos 7 días, hoy incluido (semáforo de metas, FE-86). */
    public Optional<DayValue> latest(UUID space, String code) {
        Instant now = clock.instant();
        List<DayValue> week = daily(space, now.minus(7, ChronoUnit.DAYS), now, List.of(code));
        return week.stream().filter(v -> v.value() != null).reduce((a, b) -> b);
    }

    /** Resumen de un rango con la operación del catálogo sobre los valores diarios no nulos; nulo sin valores. */
    public static Double summarize(IndicatorCatalog.RangeOp op, List<DayValue> days) {
        List<Double> values = days.stream().map(DayValue::value).filter(java.util.Objects::nonNull).toList();
        if (values.isEmpty()) {
            return null;
        }
        return switch (op) {
            case SUM -> values.stream().mapToDouble(Double::doubleValue).sum();
            case MEAN -> Stats.mean(values);
            case MAX -> values.stream().mapToDouble(Double::doubleValue).max().orElseThrow();
            case MODE -> mode(values);
        };
    }

    private static Double mode(List<Double> values) {
        Map<Double, Long> counts = new HashMap<>();
        values.forEach(v -> counts.merge(v, 1L, Long::sum));
        return counts.entrySet().stream()
                .max(Map.Entry.<Double, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey(java.util.Comparator.reverseOrder())))
                .map(Map.Entry::getKey).orElse(null);
    }

    /** Recalcula y reescribe los días cerrados de {@code [first, last]} (tarea RECALC); devuelve cuántos días escribió. */
    public int recalc(UUID space, LocalDate first, LocalDate last) {
        SpaceProfile profile = spaces.profile(space).orElseThrow();
        Instant now = clock.instant();
        int written = 0;
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
            if (storable(profile, d, now)) {
                computeDay(space, profile, d, now, true);
                written++;
            }
        }
        return written;
    }

    private Map<String, DayValue> computeDay(UUID space, SpaceProfile profile, LocalDate day, Instant now, boolean overwrite) {
        Map<String, DailyIndicators.Value> computed = DailyIndicators.compute(sources.load(space, profile, day, now));
        Map<String, DayValue> out = new HashMap<>();
        computed.forEach((code, v) -> out.put(code, new DayValue(code, day, v.value(), clamp(v.completeness()))));
        if (storable(profile, day, now)) {
            store(space, out.values(), overwrite);
        }
        return out;
    }

    private static double clamp(double c) {
        return Math.max(0, Math.min(1, c));
    }

    static boolean storable(SpaceProfile profile, LocalDate day, Instant now) {
        Instant end = day.plusDays(1).atStartOfDay(profile.timezone()).toInstant();
        Instant start = day.atStartOfDay(profile.timezone()).toInstant();
        return !end.plus(24, ChronoUnit.HOURS).isAfter(now) && start.isAfter(now.minus(RETENTION_DAYS, ChronoUnit.DAYS));
    }

    private void store(UUID space, Collection<DayValue> values, boolean overwrite) {
        String conflict = overwrite
                ? "DO UPDATE SET value = EXCLUDED.value, completeness = EXCLUDED.completeness, computed_at = now()"
                : "DO NOTHING";
        for (DayValue v : values) {
            jdbc.sql("INSERT INTO indicator_day (space_id, indicator_code, day, value, completeness) VALUES (?, ?, ?, ?, ?) "
                            + "ON CONFLICT (space_id, indicator_code, day) " + conflict)
                    .param(space).param(v.code()).param(v.day()).param(v.value()).param((float) v.completeness()).update();
        }
    }

    private Map<LocalDate, Map<String, DayValue>> stored(UUID space, LocalDate first, LocalDate last) {
        Map<LocalDate, Map<String, DayValue>> out = new HashMap<>();
        jdbc.sql("""
                        SELECT indicator_code, day, value, completeness FROM indicator_day
                        WHERE space_id = ? AND day BETWEEN ? AND ?
                        """)
                .param(space).param(first).param(last)
                .query((rs, i) -> {
                    double value = rs.getDouble(3);
                    Double stored = rs.wasNull() ? null : value;
                    float completeness = rs.getFloat(4);
                    // Filas anteriores a INV-03: un cero con completitud 0 es ausencia de dato, salvo IND-22 e IND-24, cuya medida es la cobertura.
                    DayValue v = new DayValue(rs.getString(1), rs.getObject(2, LocalDate.class), completeness <= 0 && !DailyIndicators.isCoverageMeasure(rs.getString(1)) ? null : stored,
                            completeness);
                    return out.computeIfAbsent(v.day(), d -> new HashMap<>()).put(v.code(), v);
                }).list();
        return out;
    }
}
