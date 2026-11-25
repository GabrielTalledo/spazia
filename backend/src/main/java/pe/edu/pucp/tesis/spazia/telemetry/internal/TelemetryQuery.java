package pe.edu.pucp.tesis.spazia.telemetry.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Lttb;
import pe.edu.pucp.tesis.spazia.shared.OccupancySnapshot;
import pe.edu.pucp.tesis.spazia.shared.OccupancyView;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Lectura de {@code telemetry} (RF-07, RF-08, INV-03): condiciones actuales con la edad calculada en el servidor y series con granularidad
 * automática, a lo sumo 500 puntos (LTTB, OC-02) y huecos nulos con {@code n = 0}. El día civil es el de la zona del espacio.
 */
@Component
class TelemetryQuery {

    static final int MAX_POINTS = 500;
    static final long OPEN_PERIOD_S = 60;
    static final long IDLE_PERIOD_S = 300;

    enum Granularity {
        MINUTE, HOUR, DAY;

        String code() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** Estado de una variable; {@code value} nulo = «sin dato» (INV-03) y {@code stale} indica que superó 2 periodos. */
    record State(String code, Double value, String category, Instant ts, boolean stale, long ageSeconds) {
    }

    record Occupancy(Integer count, Integer countLow, Integer countHigh, String level, Instant ts) {
    }

    record Current(UUID spaceId, List<State> states, Occupancy occupancy, long version) {
    }

    record Point(Instant ts, Double mean, Double min, Double max, int n) {
    }

    record Series(String variable, Granularity granularity, String unit, List<Point> points, double completeness) {
    }

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;
    private final OccupancyView occupancy;
    private final Clock clock;

    TelemetryQuery(JdbcClient jdbc, SpaceDirectory spaces, OccupancyView occupancy, Clock clock) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.occupancy = occupancy;
        this.clock = clock;
    }

    /** Periodo de publicación vigente: 60 s dentro del horario de apertura y {@code idle_every_s} (300 s) fuera (D-05, DLT-034). */
    static long periodSeconds(SpaceProfile profile, Instant now) {
        return profile.openingHours().isOpen(now, profile.timezone()) ? OPEN_PERIOD_S : IDLE_PERIOD_S;
    }

    Optional<SpaceProfile> profile(UUID space) {
        return spaces.profile(space);
    }

    Optional<EnabledVariable> variable(UUID space, String code) {
        return Optional.ofNullable(spaces.enabledVariables(space).get(code));
    }

    Current current(UUID space, SpaceProfile profile) {
        Instant now = clock.instant();
        long period = periodSeconds(profile, now);
        long[] version = {0};
        List<State> states = jdbc.sql("""
                        SELECT c.code, s.value, s.category, s.ts, s.updated_at, m.ts_skewed, m.ingested_at
                        FROM space_state s
                        JOIN space_variable v ON v.space_id = s.space_id AND v.variable_id = s.variable_id AND v.enabled
                        JOIN variable_catalog c ON c.variable_id = s.variable_id
                        LEFT JOIN reading_minute m ON m.space_id = s.space_id AND m.variable_id = s.variable_id AND m.ts = s.ts
                        WHERE s.space_id = ? ORDER BY c.code
                        """)
                .param(space)
                .query((rs, i) -> {
                    Instant ts = rs.getObject(4, OffsetDateTime.class).toInstant();
                    Instant updated = rs.getObject(5, OffsetDateTime.class).toInstant();
                    // Una fila con reloj del nodo atrasado cuenta su edad desde que el servidor la recibió (X-19).
                    boolean skewed = rs.getBoolean(6) && rs.getObject(7) != null;
                    Instant reference = skewed ? rs.getObject(7, OffsetDateTime.class).toInstant() : ts;
                    long age = Math.max(0, Duration.between(reference, now).getSeconds());
                    boolean stale = age > 2 * period;
                    Double value = rs.getObject(2) == null || stale ? null : rs.getDouble(2);
                    version[0] = Math.max(version[0], micros(updated));
                    return new State(rs.getString(1), value, value == null ? null : rs.getString(3), ts, stale, age);
                }).list();
        return new Current(space, states, occupancyState(space, now, period), version[0]);
    }

    private Occupancy occupancyState(UUID space, Instant now, long period) {
        OccupancySnapshot s = occupancy.latest(space).orElse(null);
        if (s == null) {
            return new Occupancy(null, null, null, null, null);
        }
        boolean stale = Duration.between(s.ts(), now).getSeconds() > 2 * period;
        return stale ? new Occupancy(null, null, null, null, s.ts())
                : new Occupancy(s.count(), s.countLow(), s.countHigh(), s.level(), s.ts());
    }

    static long micros(Instant t) {
        return Math.addExact(Math.multiplyExact(t.getEpochSecond(), 1_000_000L), t.getNano() / 1_000L);
    }

    /** La granularidad pedida solo se acepta si no es más fina que la que cabe en 500 puntos. */
    static Granularity choose(Instant from, Instant to, Granularity requested) {
        Duration span = Duration.between(from, to);
        Granularity auto = span.toMinutes() <= MAX_POINTS ? Granularity.MINUTE
                : span.toHours() <= MAX_POINTS ? Granularity.HOUR : Granularity.DAY;
        return requested != null && requested.compareTo(auto) > 0 ? requested : auto;
    }

    Series series(UUID space, EnabledVariable variable, ZoneId tz, Instant from, Instant to, Granularity requested) {
        Granularity g = choose(from, to, requested);
        Map<Instant, Point> found = fetch(space, variable.variableId(), g, from, to, tz);
        List<Point> grid = new ArrayList<>();
        for (Instant t : buckets(from, to, g, tz)) {
            grid.add(found.getOrDefault(t, new Point(t, null, null, null, 0)));
        }
        double completeness = grid.isEmpty() ? 0 : (double) grid.stream().filter(p -> p.n() > 0).count() / grid.size();
        return new Series(variable.code(), g, spaces.variableUnit(variable.variableId()), reduce(grid), completeness);
    }

    /** Sobre 500 puntos: LTTB sobre la media de los puntos con dato, más el primero y el último del rango (extremos). */
    private static List<Point> reduce(List<Point> grid) {
        if (grid.size() <= MAX_POINTS) {
            return grid;
        }
        List<Point> valid = grid.stream().filter(p -> p.mean() != null).toList();
        List<Point> kept = new ArrayList<>(Lttb.downsample(valid, MAX_POINTS - 2, p -> p.ts().toEpochMilli(), Point::mean));
        for (Point edge : List.of(grid.get(0), grid.get(grid.size() - 1))) {
            if (!kept.contains(edge)) {
                kept.add(edge);
            }
        }
        kept.sort((a, b) -> a.ts().compareTo(b.ts()));
        return kept;
    }

    static List<Instant> buckets(Instant from, Instant to, Granularity g, ZoneId tz) {
        List<Instant> out = new ArrayList<>();
        switch (g) {
            case MINUTE -> step(from.truncatedTo(ChronoUnit.MINUTES), to, ChronoUnit.MINUTES, out);
            case HOUR -> step(from.truncatedTo(ChronoUnit.HOURS), to, ChronoUnit.HOURS, out);
            case DAY -> {
                for (LocalDate d = LocalDate.ofInstant(from, tz); d.atStartOfDay(tz).toInstant().isBefore(to); d = d.plusDays(1)) {
                    out.add(d.atStartOfDay(tz).toInstant());
                }
            }
        }
        return out;
    }

    private static void step(Instant start, Instant to, ChronoUnit unit, List<Instant> out) {
        for (Instant t = start; t.isBefore(to); t = t.plus(1, unit)) {
            out.add(t);
        }
    }

    private Map<Instant, Point> fetch(UUID space, short variable, Granularity g, Instant from, Instant to, ZoneId tz) {
        Map<Instant, Point> out = new HashMap<>();
        boolean day = g == Granularity.DAY;
        String key = g == Granularity.MINUTE ? "ts" : g == Granularity.HOUR ? "hour" : "day";
        ChronoUnit unit = g == Granularity.MINUTE ? ChronoUnit.MINUTES : ChronoUnit.HOURS;
        Object lower = day ? LocalDate.ofInstant(from, tz) : ReadingStore.utc(from.truncatedTo(unit));
        Object upper = day ? LocalDate.ofInstant(to, tz) : ReadingStore.utc(to);
        jdbc.sql("SELECT " + key + ", mean, min, max, n FROM reading_" + g.code() + " WHERE space_id = ? AND variable_id = ? AND "
                        + key + " >= ? AND " + key + (day ? " <= ?" : " < ?"))
                .param(space).param(variable).param(lower).param(upper)
                .query((rs, i) -> {
                    Instant t = day ? rs.getObject(1, LocalDate.class).atStartOfDay(tz).toInstant()
                            : rs.getObject(1, OffsetDateTime.class).toInstant();
                    int n = rs.getInt(5);
                    return new Point(t, n == 0 ? null : real(rs, 2), n == 0 ? null : real(rs, 3), n == 0 ? null : real(rs, 4), n);
                }).list().forEach(p -> out.put(p.ts(), p));
        return out;
    }

    private static Double real(java.sql.ResultSet rs, int column) throws java.sql.SQLException {
        double v = rs.getDouble(column);
        return rs.wasNull() ? null : v;
    }
}
