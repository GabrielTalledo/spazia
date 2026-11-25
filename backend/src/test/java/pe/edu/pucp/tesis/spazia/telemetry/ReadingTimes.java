package pe.edu.pucp.tesis.spazia.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Recálculo independiente (en Java) de las horas y los días desde los minutos guardados: el oráculo de INV-18. */
final class ReadingTimes {

    private ReadingTimes() {
    }

    static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private record Row(Instant ts, Double mean, Double min, Double max, int n) {
    }

    private static final class Acc {
        double sum;
        int n;
        Double min;
        Double max;

        void add(Row r) {
            n += r.n();
            if (r.n() > 0) {
                sum += r.mean() * r.n();
                min = min == null ? r.min() : Math.min(min, r.min());
                max = max == null ? r.max() : Math.max(max, r.max());
            }
        }
    }

    static void assertAggregatesMatchMinutes(JdbcClient jdbc, UUID space, ZoneId zone) {
        List<Row> minutes = jdbc.sql("SELECT ts, mean, min, max, n FROM reading_minute WHERE space_id = ? AND variable_id = 1")
                .param(space)
                .query((rs, i) -> new Row(rs.getObject(1, OffsetDateTime.class).toInstant(), real(rs.getObject(2)), real(rs.getObject(3)),
                        real(rs.getObject(4)), rs.getInt(5)))
                .list();
        Map<Instant, Acc> hours = new HashMap<>();
        Map<LocalDate, Acc> days = new HashMap<>();
        for (Row r : minutes) {
            hours.computeIfAbsent(r.ts().truncatedTo(ChronoUnit.HOURS), k -> new Acc()).add(r);
            days.computeIfAbsent(LocalDate.ofInstant(r.ts(), zone), k -> new Acc()).add(r);
        }
        assertThat(count(jdbc, "reading_hour", space)).isEqualTo(hours.size());
        assertThat(count(jdbc, "reading_day", space)).isEqualTo(days.size());
        hours.forEach((hour, acc) -> check(jdbc.sql("SELECT n, sum, min, max, mean FROM reading_hour WHERE space_id = ? AND hour = ?")
                .param(space).param(utc(hour)).query().singleRow(), acc));
        days.forEach((day, acc) -> check(jdbc.sql("SELECT n, sum, min, max, mean FROM reading_day WHERE space_id = ? AND day = ?")
                .param(space).param(day).query().singleRow(), acc));
    }

    private static Double real(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private static long count(JdbcClient jdbc, String table, UUID space) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE space_id = ?").param(space).query(Long.class).single();
    }

    private static void check(Map<String, Object> row, Acc acc) {
        assertThat(((Number) row.get("n")).intValue()).isEqualTo(acc.n);
        assertThat(((Number) row.get("sum")).doubleValue()).isCloseTo(acc.sum, within(1e-3));
        if (acc.n == 0) {
            assertThat(row.get("mean")).isNull();
            assertThat(row.get("min")).isNull();
            assertThat(row.get("max")).isNull();
        } else {
            assertThat(((Number) row.get("mean")).doubleValue()).isCloseTo(acc.sum / acc.n, within(1e-3));
            assertThat(((Number) row.get("min")).doubleValue()).isCloseTo(acc.min, within(1e-4));
            assertThat(((Number) row.get("max")).doubleValue()).isCloseTo(acc.max, within(1e-4));
        }
    }
}
