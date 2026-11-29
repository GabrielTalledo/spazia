package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Filas de un conjunto publicado (FE-90, SPEC-030 R18): se calculan de los agregados por hora o por día de los espacios que hoy
 * exponen datos públicos, sin copiarlos, y salen ya suprimidas; solo nombre de espacio, variable y cifras.
 */
@Component
class OpenDatasetRows {

    static final int MAX_DAYS = 366;

    /** Celda publicada; {@code value}, {@code min}, {@code max} y {@code n} nulos si se suprimió o no hay dato. */
    record Row(Instant periodStart, String space, String variable, Double value, Double min, Double max, Integer n,
               boolean suppressed) {
    }

    /** Página en orden de periodo; {@code next} nulo cuando no quedan filas. */
    record Result(List<Row> items, Cursor next) {
    }

    private record Cell(UUID key, Instant periodStart, String space, String variable, Double value, Double min, Double max,
                        long n) {
    }

    private static final String SPACES = """
            FROM open_dataset_space ds
            JOIN space s ON s.space_id = ds.space_id AND s.public_data_enabled AND s.status <> 'archived'
            """;

    // Los minutos con dato se cuentan solo para las filas de la página (índice pk_reading_minute).
    private static final String ENVIRONMENT = """
            SELECT c.row_key, c.period_start, c.space_name, c.variable, c.value, c.low, c.high, m.minutes AS n
            FROM (
                SELECT %1$s AS period_start, %2$s AS period_end, s.space_id, v.variable_id, s.name AS space_name,
                       v.code AS variable, a.mean AS value, a.min AS low, a.max AS high,
                       md5(s.space_id::text || '|' || v.code)::uuid AS row_key
                %3$s
                JOIN %4$s a ON a.space_id = s.space_id
                JOIN variable_catalog v ON v.variable_id = a.variable_id AND v.code = ANY (string_to_array(:variables, ','))
                WHERE ds.dataset_id = :dataset AND %5$s
                  AND (%1$s, md5(s.space_id::text || '|' || v.code)::uuid) > (:afterTs, :afterKey)
                ORDER BY period_start, row_key LIMIT :limit
            ) c
            CROSS JOIN LATERAL (
                SELECT count(DISTINCT date_trunc('minute', r.ts)) AS minutes FROM reading_minute r
                WHERE r.space_id = c.space_id AND r.variable_id = c.variable_id
                  AND r.ts >= c.period_start AND r.ts < c.period_end AND r.n > 0
            ) m
            ORDER BY c.period_start, c.row_key
            """;

    private static final String OCCUPANCY = """
            SELECT * FROM (
                SELECT md5(s.space_id::text || '|occupancy')::uuid AS row_key, %1$s AS period_start, s.name AS space_name,
                       'occupancy' AS variable, sum(a.mean) AS value, NULL::real AS low, sum(a.max) AS high,
                       max(a.n_valid) AS n
                %3$s
                JOIN %4$s a ON a.space_id = s.space_id
                WHERE ds.dataset_id = :dataset AND %5$s
                GROUP BY %6$s, s.space_id
            ) c
            WHERE (c.period_start, c.row_key) > (:afterTs, :afterKey)
            ORDER BY c.period_start, c.row_key LIMIT :limit
            """;

    private static final String HOUR_RANGE = """
            a.hour >= :floor AND a.hour < :ceiling AND (a.hour AT TIME ZONE s.timezone)::date BETWEEN :from AND :to""";
    private static final String DAY_START = "(a.day::timestamp AT TIME ZONE s.timezone)";
    private static final String DAY_END = "((a.day + 1)::timestamp AT TIME ZONE s.timezone)";
    private static final String DAY_RANGE = "a.day BETWEEN :from AND :to";

    private final JdbcClient jdbc;
    private final OpenDatasetStore store;

    OpenDatasetRows(JdbcClient jdbc, OpenDatasetStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    /** Vacío si el conjunto no existe o no está publicado; el rango pedido se recorta al periodo del conjunto. */
    Optional<Result> page(String slug, LocalDate from, LocalDate to, Cursor after, int limit) {
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS || limit < 1) {
            throw new IllegalArgumentException("Rango de datos abiertos no admitido");
        }
        return store.findPublished(slug).map(d -> {
            LocalDate first = from.isBefore(d.from()) ? d.from() : from;
            LocalDate last = d.to() != null && to.isAfter(d.to()) ? d.to() : to;
            return last.isBefore(first) ? new Result(List.of(), null) : read(d, first, last, after, limit);
        });
    }

    private Result read(OpenDatasetStore.Dataset d, LocalDate from, LocalDate to, Cursor after, int limit) {
        boolean occupancy = "occupancy".equals(d.kind());
        var query = jdbc.sql(sql(occupancy, "hour".equals(d.granularity())))
                .param("dataset", d.id()).param("from", from).param("to", to)
                .param("afterTs", utc(after == null ? Instant.EPOCH : after.ts()))
                .param("afterKey", after == null ? new UUID(0, 0) : after.id())
                .param("limit", limit + 1);
        if (!occupancy) {
            query = query.param("variables", String.join(",", d.variables()));
        }
        if ("hour".equals(d.granularity())) {
            // Margen de un día para que cualquier zona horaria quede dentro del tramo que usa la partición.
            query = query.param("floor", utc(from.minusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)))
                    .param("ceiling", utc(to.plusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC)));
        }
        List<Cell> cells = query.query((rs, i) -> cell(rs)).list();
        boolean more = cells.size() > limit;
        List<Cell> shown = more ? cells.subList(0, limit) : cells;
        List<Row> rows = new ArrayList<>(shown.size());
        shown.forEach(c -> rows.add(row(c, occupancy, d.kMin())));
        Cell last = more ? shown.getLast() : null;
        return new Result(rows, last == null ? null : new Cursor(last.periodStart(), last.key()));
    }

    private static String sql(boolean occupancy, boolean hourly) {
        String start = hourly ? "a.hour" : DAY_START;
        String end = hourly ? "a.hour + interval '1 hour'" : DAY_END;
        String range = hourly ? HOUR_RANGE : DAY_RANGE;
        String table = (occupancy ? "occupancy_" : "reading_") + (hourly ? "hour" : "day");
        String group = hourly ? "a.hour" : "a.day";
        return occupancy ? OCCUPANCY.formatted(start, end, SPACES, table, range, group)
                : ENVIRONMENT.formatted(start, end, SPACES, table, range);
    }

    private static Row row(Cell c, boolean occupancy, int k) {
        boolean suppressed = occupancy ? Suppression.occupancy(c.value(), c.max(), k) : Suppression.environment(c.n(), k);
        if (suppressed) {
            return new Row(c.periodStart(), c.space(), c.variable(), null, null, null, null, true);
        }
        return new Row(c.periodStart(), c.space(), c.variable(), round(c.value()), round(c.min()), round(c.max()),
                (int) c.n(), false);
    }

    private static Cell cell(ResultSet rs) throws SQLException {
        return new Cell(rs.getObject("row_key", UUID.class), rs.getObject("period_start", OffsetDateTime.class).toInstant(),
                rs.getString("space_name"), rs.getString("variable"), number(rs, "value"), number(rs, "low"),
                number(rs, "high"), rs.getLong("n"));
    }

    private static Double number(ResultSet rs, String column) throws SQLException {
        Number n = (Number) rs.getObject(column);
        return n == null ? null : n.doubleValue();
    }

    private static Double round(Double v) {
        return v == null ? null : BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP).doubleValue();
    }

    private static OffsetDateTime utc(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }
}
