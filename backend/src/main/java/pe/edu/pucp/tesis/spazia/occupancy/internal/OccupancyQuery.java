package pe.edu.pucp.tesis.spazia.occupancy.internal;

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
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Lttb;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Serie de ocupación de una zona, o de todas sumadas por instante si no se indica zona (RF-08, R20, OC-02): minuto si el rango cabe en 500 minutos, hora si cabe en 500 horas y día si
 * no; sobre 500 puntos, LTTB conserva los extremos. Los huecos salen como nulos con {@code n_valid = 0}, nunca como 0 (INV-03).
 */
@Component
class OccupancyQuery {

    static final int MAX_POINTS = 500;

    enum Granularity {
        MINUTE, HOUR, DAY;

        String code() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    record Point(Instant ts, Double mean, Integer max, int nValid, int nExpected) {
    }

    record Series(UUID zoneId, Granularity granularity, List<Point> points) {
    }

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;

    OccupancyQuery(JdbcClient jdbc, SpaceDirectory spaces) {
        this.jdbc = jdbc;
        this.spaces = spaces;
    }

    /** La granularidad pedida solo se acepta si no es más fina que la que cabe en 500 puntos. */
    static Granularity choose(Instant from, Instant to, Granularity requested) {
        Duration span = Duration.between(from, to);
        Granularity auto = span.toMinutes() <= MAX_POINTS ? Granularity.MINUTE
                : span.toHours() <= MAX_POINTS ? Granularity.HOUR : Granularity.DAY;
        return requested != null && requested.compareTo(auto) > 0 ? requested : auto;
    }

    Series series(UUID space, UUID zone, Instant from, Instant to, Granularity requested) {
        Granularity g = choose(from, to, requested);
        ZoneId tz = spaces.timezone(space);
        Map<Instant, Point> found = switch (g) {
            case MINUTE -> minutes(space, zone, from, to);
            case HOUR -> hours(space, zone, from, to);
            case DAY -> days(space, zone, from, to, tz);
        };
        List<Point> grid = new ArrayList<>();
        for (Instant t : buckets(from, to, g, tz)) {
            grid.add(found.getOrDefault(t, new Point(t, null, null, 0, g == Granularity.MINUTE ? 1 : 0)));
        }
        return new Series(zone, g, reduce(grid));
    }

    /** Sobre 500 puntos: LTTB sobre la media de los puntos con dato, más el primero y el último del rango. */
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

    private static List<Instant> buckets(Instant from, Instant to, Granularity g, ZoneId tz) {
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

    private static Double mean(java.sql.ResultSet rs) throws java.sql.SQLException {
        double v = rs.getDouble(2);
        return rs.wasNull() ? null : v;
    }

    private static Integer max(java.sql.ResultSet rs) throws java.sql.SQLException {
        int v = rs.getInt(3);
        return rs.wasNull() ? null : v;
    }

    private static String scope(UUID zone) {
        return zone == null ? "" : "AND zone_id = :zone ";
    }

    private JdbcClient.StatementSpec bind(String sql, UUID space, UUID zone) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql).param("space", space);
        return zone == null ? spec : spec.param("zone", zone);
    }

    /** Sin zona suma las zonas por instante; el máximo de la suma es la suma de los máximos (cota superior, sin dato si todas nulas). */
    private Map<Instant, Point> minutes(UUID space, UUID zone, Instant from, Instant to) {
        Map<Instant, Point> out = new HashMap<>();
        bind("SELECT ts, sum(count), count(count) FROM occupancy_count WHERE space_id = :space " + scope(zone)
                        + "AND ts >= :from AND ts < :to GROUP BY ts", space, zone)
                .param("from", OccupancyStore.utc(from.truncatedTo(ChronoUnit.MINUTES))).param("to", OccupancyStore.utc(to))
                .query((rs, i) -> {
                    Instant t = rs.getObject(1, OffsetDateTime.class).toInstant().truncatedTo(ChronoUnit.MINUTES);
                    boolean has = rs.getInt(3) > 0;
                    Integer c = has ? rs.getInt(2) : null;
                    return new Point(t, c == null ? null : c.doubleValue(), c, has ? 1 : 0, 1);
                }).list().forEach(p -> out.put(p.ts(), p));
        return out;
    }

    private Map<Instant, Point> hours(UUID space, UUID zone, Instant from, Instant to) {
        Map<Instant, Point> out = new HashMap<>();
        bind("SELECT hour, sum(mean), sum(max), max(n_valid), max(n_expected) FROM occupancy_hour WHERE space_id = :space "
                        + scope(zone) + "AND hour >= :from AND hour < :to GROUP BY hour", space, zone)
                .param("from", OccupancyStore.utc(from.truncatedTo(ChronoUnit.HOURS))).param("to", OccupancyStore.utc(to))
                .query((rs, i) -> new Point(rs.getObject(1, OffsetDateTime.class).toInstant(), mean(rs), max(rs), rs.getInt(4),
                        rs.getInt(5)))
                .list().forEach(p -> out.put(p.ts(), p));
        return out;
    }

    private Map<Instant, Point> days(UUID space, UUID zone, Instant from, Instant to, ZoneId tz) {
        Map<Instant, Point> out = new HashMap<>();
        bind("SELECT day, sum(mean), sum(max), max(n_valid), max(n_expected) FROM occupancy_day WHERE space_id = :space "
                        + scope(zone) + "AND day >= :from AND day <= :to GROUP BY day", space, zone)
                .param("from", LocalDate.ofInstant(from, tz)).param("to", LocalDate.ofInstant(to, tz))
                .query((rs, i) -> new Point(rs.getObject(1, LocalDate.class).atStartOfDay(tz).toInstant(), mean(rs), max(rs),
                        rs.getInt(4), rs.getInt(5)))
                .list().forEach(p -> out.put(p.ts(), p));
        return out;
    }
}
