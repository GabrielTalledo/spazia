package pe.edu.pucp.tesis.spazia.telemetry.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.telemetry.PublicReadingSeries;

/** Series públicas sobre {@code reading_hour} y {@code reading_day} (SPEC-022 R4), tablas propias de este módulo. */
@Component
class JdbcPublicReadingSeries implements PublicReadingSeries {

    private final JdbcClient jdbc;

    JdbcPublicReadingSeries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<HourPoint> hourly(UUID spaceId, short variableId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT hour, mean, min, max, n FROM reading_hour
                        WHERE space_id = ? AND variable_id = ? AND hour >= ? AND hour < ? ORDER BY hour""")
                .param(spaceId).param(variableId).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> new HourPoint(rs.getTimestamp(1).toInstant(), num(rs.getObject(2)), num(rs.getObject(3)),
                        num(rs.getObject(4)), rs.getInt(5)))
                .list();
    }

    @Override
    public List<DayPoint> daily(UUID spaceId, short variableId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT day, mean, min, max, n FROM reading_day
                        WHERE space_id = ? AND variable_id = ? AND day >= ? AND day < ? ORDER BY day""")
                .param(spaceId).param(variableId).param(from).param(to)
                .query((rs, i) -> new DayPoint(rs.getObject(1, LocalDate.class), num(rs.getObject(2)), num(rs.getObject(3)),
                        num(rs.getObject(4)), rs.getInt(5)))
                .list();
    }

    private static Double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }
}
