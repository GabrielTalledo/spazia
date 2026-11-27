package pe.edu.pucp.tesis.spazia.reporting.internal.exports;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorCatalog;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorSources;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges.Granularity;

/**
 * Conjuntos exportables por espacio (FE-48, RF-15): lecturas, ocupación, reservas, alertas e indicadores en {@code [from, to)},
 * leídos tal cual de su tabla fuente para que el archivo sume lo mismo que la base. No incluye datos personales: una reserva sale
 * sin la persona que la hizo (RNF-09).
 */
@Service
public class ExportService {

    public enum Dataset { READINGS, OCCUPANCY, RESERVATIONS, ALERTS, INDICATORS }

    /** Máximo de filas por archivo por omisión (FE-48); por encima la petición se rechaza con 422 y el rango debe acortarse. */
    public static final int DEFAULT_MAX_ROWS = 200_000;

    /** Consulta de un conjunto: encabezados, SQL con parámetros {@code space, from, to} y si el rango es por fecha. */
    record Query(String sheet, List<String> headers, String sql, boolean byDate) {
    }

    private final JdbcClient jdbc;
    private final int maxRows;

    ExportService(JdbcClient jdbc, @Value("${spazia.reports.export-max-rows:" + DEFAULT_MAX_ROWS + "}") int maxRows) {
        this.jdbc = jdbc;
        this.maxRows = maxRows;
    }

    /** Tope vigente de filas por archivo; configurable con {@code spazia.reports.export-max-rows} (ADR-0015). */
    public int maxRows() {
        return maxRows;
    }

    public long count(UUID space, Dataset dataset, Granularity g, Instant from, Instant to) {
        Query q = query(dataset, g);
        return jdbc.sql("SELECT count(*) FROM (" + q.sql() + ") q").params(params(space, q, from, to)).query(Long.class).single();
    }

    public ExportWriter.Table table(UUID space, Dataset dataset, Granularity g, Instant from, Instant to) {
        Query q = query(dataset, g);
        List<Object[]> rows = jdbc.sql(q.sql()).params(params(space, q, from, to))
                .query((rs, i) -> row(rs, q.headers().size(), dataset)).list();
        return new ExportWriter.Table(q.sheet(), q.headers(), rows);
    }

    private static List<Object> params(UUID space, Query q, Instant from, Instant to) {
        return List.of(space, q.byDate() ? (Object) LocalDate.ofInstant(from, java.time.ZoneOffset.UTC) : IndicatorSources.utc(from),
                q.byDate() ? (Object) LocalDate.ofInstant(to, java.time.ZoneOffset.UTC) : IndicatorSources.utc(to));
    }

    private static Object[] row(ResultSet rs, int columns, Dataset dataset) throws SQLException {
        Object[] out = new Object[columns];
        for (int c = 0; c < columns; c++) {
            Object v = rs.getObject(c + 1);
            out[c] = v instanceof OffsetDateTime t ? t.toInstant().toString()
                    : v instanceof java.sql.Timestamp ts ? ts.toInstant().toString()
                    : v instanceof java.sql.Date d ? d.toLocalDate().toString()
                    : v instanceof UUID || v instanceof String ? v.toString() : v;
        }
        if (dataset == Dataset.INDICATORS) {
            out[2] = IndicatorCatalog.find((String) out[1]).map(IndicatorCatalog.Definition::name).orElse(null);
        }
        return out;
    }

    static Query query(Dataset dataset, Granularity g) {
        return switch (dataset) {
            case READINGS -> readings(g);
            case OCCUPANCY -> occupancy(g);
            case RESERVATIONS -> new Query("reservas", List.of("reservation_id", "starts_at", "ends_at", "status", "party_size",
                    "checked_in_at", "cancelled_at", "created_at"), """
                    SELECT reservation_id, starts_at, ends_at, status, party_size, checked_in_at, cancelled_at, created_at
                    FROM reservation WHERE space_id = ? AND starts_at >= ? AND starts_at < ? ORDER BY starts_at, reservation_id
                    """, false);
            case ALERTS -> new Query("alertas", List.of("alert_id", "source", "variable", "severity", "state", "opened_at",
                    "acknowledged_at", "closed_at", "trigger_value"), """
                    SELECT a.alert_id, r.source, v.code, a.severity, a.state, a.opened_at, a.acknowledged_at, a.closed_at, a.trigger_value
                    FROM alert a JOIN alert_rule r ON r.alert_rule_id = a.alert_rule_id
                    LEFT JOIN variable_catalog v ON v.variable_id = r.variable_id
                    WHERE a.space_id = ? AND a.opened_at >= ? AND a.opened_at < ? ORDER BY a.opened_at, a.alert_id
                    """, false);
            case INDICATORS -> new Query("indicadores", List.of("day", "indicator_code", "name", "value", "completeness"), """
                    SELECT day, indicator_code, NULL, value, completeness FROM indicator_day
                    WHERE space_id = ? AND day >= ? AND day < ? ORDER BY day, indicator_code
                    """, true);
        };
    }

    private static Query readings(Granularity g) {
        String table = switch (g) {
            case MINUTE -> "reading_minute r";
            case HOUR -> "reading_hour r";
            case DAY -> "reading_day r";
        };
        String ts = switch (g) {
            case MINUTE -> "r.ts";
            case HOUR -> "r.hour";
            case DAY -> "r.day";
        };
        return new Query("lecturas", List.of(g == Granularity.DAY ? "day" : "ts", "variable", "unit", "mean", "min", "max", "n"),
                "SELECT " + ts + ", v.code, v.unit, r.mean, r.min, r.max, r.n FROM " + table
                        + " JOIN variable_catalog v ON v.variable_id = r.variable_id WHERE r.space_id = ? AND " + ts + " >= ? AND " + ts
                        + " < ? ORDER BY " + ts + ", v.code", g == Granularity.DAY);
    }

    private static Query occupancy(Granularity g) {
        if (g == Granularity.MINUTE) {
            return new Query("ocupacion", List.of("ts", "zone", "count", "count_low", "count_high", "quality"), """
                    SELECT o.ts, z.name, o.count, o.count_low, o.count_high, o.quality FROM occupancy_count o
                    JOIN zone z ON z.zone_id = o.zone_id
                    WHERE o.space_id = ? AND o.ts >= ? AND o.ts < ? ORDER BY o.ts, z.name
                    """, false);
        }
        String table = g == Granularity.HOUR ? "occupancy_hour" : "occupancy_day";
        String ts = g == Granularity.HOUR ? "o.hour" : "o.day";
        return new Query("ocupacion", List.of(g == Granularity.DAY ? "day" : "ts", "zone", "mean", "max", "n_valid", "n_expected"),
                "SELECT " + ts + ", z.name, o.mean, o.max, o.n_valid, o.n_expected FROM " + table + " o JOIN zone z ON z.zone_id = o.zone_id"
                        + " WHERE o.space_id = ? AND " + ts + " >= ? AND " + ts + " < ? ORDER BY " + ts + ", z.name", g == Granularity.DAY);
    }
}
