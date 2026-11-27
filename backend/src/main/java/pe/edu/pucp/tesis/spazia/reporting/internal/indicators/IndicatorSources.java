package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Reúne los datos de un día para {@link DailyIndicators} (02 §6 «Fuentes»). Las series ambientales llegan por la API pública de
 * {@code telemetry}; conteos, reservas, cierres, alertas y latidos se leen en solo lectura de las tablas de sus dueños, porque esos
 * módulos aún no publican una vista de consulta (TODO(SPEC-015): sustituir por sus vistas públicas cuando existan).
 */
@Component
public class IndicatorSources {

    public static final String OCCUPANCY = "occupancy";

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;
    private final ReadingsView readings;

    IndicatorSources(JdbcClient jdbc, SpaceDirectory spaces, ReadingsView readings) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.readings = readings;
    }

    DayInputs load(UUID space, SpaceProfile profile, LocalDate day, Instant now) {
        Instant start = day.atStartOfDay(profile.timezone()).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(profile.timezone()).toInstant();
        Instant until = now.isBefore(end) ? now.truncatedTo(ChronoUnit.MINUTES) : end;
        Predicate<Instant> active = activeHours(profile, start, end);
        Map<String, Map<Instant, DayInputs.Minute>> env = new HashMap<>();
        List<EnabledVariable> vars = spaces.enabledVariables(space).values().stream().filter(v -> !OCCUPANCY.equals(v.code())).toList();
        List<Double> ages = new java.util.ArrayList<>();
        for (EnabledVariable v : vars) {
            Map<Instant, DayInputs.Minute> minutes = new HashMap<>();
            readings.minutes(space, v.code(), start, until).forEach(m -> minutes.put(m.ts(), new DayInputs.Minute(m.mean(), m.max())));
            env.put(v.code(), minutes);
            ages.addAll(ingestAges(space, v.variableId(), start, until));
        }
        return new DayInputs(day, profile.timezone(), start, end, until, active, profile.capacity(), vars.size(), env,
                occupancyMinutes(jdbc, space, start, until), reservations(space, start, end), closures(space, start, end),
                alerts(space, "opened_at", start, end), alerts(space, "closed_at", start, end), ages, nodeAssigned(space, start, end),
                heartbeats(space, start, until));
    }

    /** Horario activo del espacio; un espacio sin horario declarado cuenta el día completo para no dejar todo sin denominador. */
    static Predicate<Instant> activeHours(SpaceProfile profile, Instant start, Instant end) {
        boolean anyOpen = false;
        for (Instant t = start; t.isBefore(end) && !anyOpen; t = t.plus(1, ChronoUnit.MINUTES)) {
            anyOpen = profile.openingHours().isOpen(t, profile.timezone());
        }
        return anyOpen ? t -> profile.openingHours().isOpen(t, profile.timezone()) : t -> true;
    }

    public static OffsetDateTime utc(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    public static Instant instant(ResultSet rs, int column) throws SQLException {
        OffsetDateTime v = rs.getObject(column, OffsetDateTime.class);
        return v == null ? null : v.toInstant();
    }

    private List<Double> ingestAges(UUID space, short variable, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT EXTRACT(EPOCH FROM ingested_at - ts) FROM reading_minute
                        WHERE space_id = ? AND variable_id = ? AND ts >= ? AND ts < ? AND n > 0 AND NOT ts_skewed
                        """)
                .param(space).param(variable).param(utc(from)).param(utc(to))
                .query((rs, i) -> Math.max(0, rs.getDouble(1))).list();
    }

    /** Personas por minuto: media de cada zona dentro del minuto y suma de zonas; solo capturas con conteo válido. */
    public static Map<Instant, DayInputs.Occupancy> occupancyMinutes(JdbcClient jdbc, UUID space, Instant from, Instant to) {
        Map<Instant, DayInputs.Occupancy> out = new HashMap<>();
        jdbc.sql("""
                        SELECT minute, SUM(c), BOOL_OR(h) FROM (
                            SELECT date_trunc('minute', ts) AS minute, zone_id, AVG(count) AS c, BOOL_OR(level = 'high') AS h
                            FROM occupancy_count
                            WHERE space_id = ? AND ts >= ? AND ts < ? AND count IS NOT NULL
                            GROUP BY 1, 2) z
                        GROUP BY minute
                        """)
                .param(space).param(utc(from)).param(utc(to))
                .query((rs, i) -> out.put(instant(rs, 1), new DayInputs.Occupancy(rs.getDouble(2), rs.getBoolean(3)))).list();
        return out;
    }

    private List<DayInputs.Reservation> reservations(UUID space, Instant start, Instant end) {
        return jdbc.sql("""
                        SELECT app_user_id, status, starts_at, ends_at FROM reservation
                        WHERE space_id = ? AND starts_at >= ? AND starts_at < ?
                        """)
                .param(space).param(utc(start)).param(utc(end))
                .query((rs, i) -> new DayInputs.Reservation(rs.getObject(1, UUID.class), rs.getString(2), instant(rs, 3), instant(rs, 4)))
                .list();
    }

    private List<DayInputs.Closure> closures(UUID space, Instant start, Instant end) {
        return jdbc.sql("""
                        SELECT lower(cs.slot), upper(cs.slot) FROM closure c
                        JOIN calendar_slot cs ON cs.space_id = c.space_id AND cs.calendar_slot_id = c.calendar_slot_id
                        WHERE c.space_id = ? AND cs.status = 'active' AND cs.slot && tstzrange(?, ?)
                        """)
                .param(space).param(utc(start)).param(utc(end))
                .query((rs, i) -> new DayInputs.Closure(instant(rs, 1), instant(rs, 2))).list();
    }

    private List<DayInputs.Alert> alerts(UUID space, String column, Instant start, Instant end) {
        return jdbc.sql("SELECT opened_at, acknowledged_at, closed_at FROM alert WHERE space_id = ? AND " + column + " >= ? AND "
                        + column + " < ?")
                .param(space).param(utc(start)).param(utc(end))
                .query((rs, i) -> new DayInputs.Alert(instant(rs, 1), instant(rs, 2), instant(rs, 3))).list();
    }

    private boolean nodeAssigned(UUID space, Instant start, Instant end) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM node_assignment WHERE space_id = ? AND valid && tstzrange(?, ?))")
                .param(space).param(utc(start)).param(utc(end)).query(Boolean.class).single();
    }

    /** Latidos de los nodos asignados al espacio mientras lo estuvieron (03 D-04: un nodo por espacio en cada instante). */
    private List<DayInputs.Heartbeat> heartbeats(UUID space, Instant start, Instant until) {
        return jdbc.sql("""
                        SELECT h.ts, h.soc_temp_c, h.valid_capture_ratio FROM node_assignment a
                        JOIN node_heartbeat h ON h.node_id = a.node_id AND h.ts >= ? AND h.ts < ? AND a.valid @> h.ts
                        WHERE a.space_id = ? AND a.valid && tstzrange(?, ?)
                        """)
                .param(utc(start)).param(utc(until)).param(space).param(utc(start)).param(utc(until))
                .query((rs, i) -> {
                    float ratio = rs.getFloat(3);
                    return new DayInputs.Heartbeat(instant(rs, 1), rs.getFloat(2), rs.wasNull() ? null : (double) ratio);
                }).list();
    }
}
