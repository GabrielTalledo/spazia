package pe.edu.pucp.tesis.spazia.occupancy.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.occupancy.PublicOccupancySeries;

/** Series públicas de aforo sobre {@code occupancy_hour} y {@code occupancy_day} (SPEC-022 R4), tablas propias de este módulo. */
@Component
class JdbcPublicOccupancySeries implements PublicOccupancySeries {

    private final JdbcClient jdbc;

    JdbcPublicOccupancySeries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<HourPoint> hourly(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT hour, sum(mean), sum(max), sum(n_valid) FROM occupancy_hour
                        WHERE space_id = ? AND hour >= ? AND hour < ? GROUP BY hour ORDER BY hour""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> new HourPoint(rs.getTimestamp(1).toInstant(), num(rs.getObject(2)), num(rs.getObject(3)),
                        rs.getInt(4)))
                .list();
    }

    @Override
    public List<DayPoint> daily(UUID spaceId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT day, sum(mean), sum(max), sum(n_valid) FROM occupancy_day
                        WHERE space_id = ? AND day >= ? AND day < ? GROUP BY day ORDER BY day""")
                .param(spaceId).param(from).param(to)
                .query((rs, i) -> new DayPoint(rs.getObject(1, LocalDate.class), num(rs.getObject(2)), num(rs.getObject(3)),
                        rs.getInt(4)))
                .list();
    }

    private static Double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }
}
