package pe.edu.pucp.tesis.spazia.reporting.internal.goals;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorService;

/**
 * Metas por indicador y semáforo (FE-86, tabla {@code indicator_goal}): verde si el último valor cumple el umbral de aviso, rojo si
 * alcanza el de alerta y ámbar entre ambos, según el sentido de la meta; sin valor reciente, {@code none}: nunca se adivina.
 */
@Service
public class GoalService {

    public record Goal(String code, String direction, double warn, double alert, Instant updatedAt) {
    }

    public record Status(Goal goal, Double value, LocalDate valueDay, String light) {
    }

    private final JdbcClient jdbc;
    private final IndicatorService indicators;

    GoalService(JdbcClient jdbc, IndicatorService indicators) {
        this.jdbc = jdbc;
        this.indicators = indicators;
    }

    /** Semáforo de un valor; {@code none} si el valor es nulo. */
    public static String light(String direction, double warn, double alert, Double value) {
        if (value == null) {
            return "none";
        }
        boolean higher = "higher_is_better".equals(direction);
        if (higher ? value >= warn : value <= warn) {
            return "green";
        }
        return (higher ? value <= alert : value >= alert) ? "red" : "amber";
    }

    /** Orden válido: con «más es mejor» la alerta no supera al aviso; con «menos es mejor», no queda por debajo. */
    public static boolean ordered(String direction, double warn, double alert) {
        return "higher_is_better".equals(direction) ? alert <= warn : alert >= warn;
    }

    public List<Status> list(UUID space) {
        return goals(space, null).stream().map(g -> status(space, g)).toList();
    }

    public Optional<Status> find(UUID space, String code) {
        return goals(space, code).stream().findFirst().map(g -> status(space, g));
    }

    public Status upsert(UUID space, String code, String direction, double warn, double alert) {
        jdbc.sql("""
                        INSERT INTO indicator_goal (space_id, indicator_code, direction, warn_value, alert_value) VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (space_id, indicator_code) DO UPDATE SET direction = EXCLUDED.direction,
                            warn_value = EXCLUDED.warn_value, alert_value = EXCLUDED.alert_value, updated_at = now()
                        """)
                .param(space).param(code).param(direction).param(warn).param(alert).update();
        return find(space, code).orElseThrow();
    }

    public boolean delete(UUID space, String code) {
        return jdbc.sql("DELETE FROM indicator_goal WHERE space_id = ? AND indicator_code = ?").param(space).param(code).update() > 0;
    }

    private Status status(UUID space, Goal g) {
        Optional<IndicatorService.DayValue> last = indicators.latest(space, g.code());
        Double value = last.map(IndicatorService.DayValue::value).orElse(null);
        return new Status(g, value, last.map(IndicatorService.DayValue::day).orElse(null), light(g.direction(), g.warn(), g.alert(), value));
    }

    private List<Goal> goals(UUID space, String code) {
        return jdbc.sql("""
                        SELECT indicator_code, direction, warn_value, alert_value, updated_at FROM indicator_goal
                        WHERE space_id = ? AND (?::text IS NULL OR indicator_code = ?::text) ORDER BY indicator_code
                        """)
                .param(space).param(code).param(code)
                .query((rs, i) -> new Goal(rs.getString(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4),
                        rs.getObject(5, OffsetDateTime.class).toInstant()))
                .list();
    }
}
