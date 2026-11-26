package pe.edu.pucp.tesis.spazia.telemetry.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/** Implementa {@link ReadingsView} con consultas por clave primaria sobre {@code space_state}, {@code reading_minute} y {@code reading_hour} (AP-06). */
@Component
class JdbcReadingsView implements ReadingsView {

    private final JdbcClient jdbc;

    JdbcReadingsView(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Latest> latest(UUID spaceId, String variableCode) {
        return jdbc.sql("""
                SELECT s.value, s.ts FROM space_state s JOIN variable_catalog c ON c.variable_id = s.variable_id
                WHERE s.space_id = ? AND c.code = ? AND s.value IS NOT NULL
                """).param(spaceId).param(variableCode)
                .query((rs, i) -> new Latest(rs.getDouble(1), rs.getObject(2, OffsetDateTime.class).toInstant())).optional();
    }

    @Override
    public List<Minute> minutes(UUID spaceId, String variableCode, Instant from, Instant to) {
        return jdbc.sql("""
                SELECT m.ts, m.mean, m.min, m.max FROM reading_minute m JOIN variable_catalog c ON c.variable_id = m.variable_id
                WHERE m.space_id = ? AND c.code = ? AND m.ts >= ? AND m.ts < ? AND m.n > 0 ORDER BY m.ts
                """).param(spaceId).param(variableCode).param(ReadingStore.utc(from)).param(ReadingStore.utc(to))
                .query((rs, i) -> new Minute(rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getDouble(2), rs.getDouble(3),
                        rs.getDouble(4))).list();
    }

    @Override
    public HourlyProfile hourlyProfile(UUID spaceId, String variableCode, ZoneId zone, Instant since) {
        Map<Integer, Double> byHour = new TreeMap<>();
        jdbc.sql("""
                SELECT extract(hour FROM h.hour AT TIME ZONE ?)::int, avg(h.mean) FROM reading_hour h
                JOIN variable_catalog c ON c.variable_id = h.variable_id
                WHERE h.space_id = ? AND c.code = ? AND h.hour >= ? AND h.n > 0 GROUP BY 1
                """).param(zone.getId()).param(spaceId).param(variableCode).param(ReadingStore.utc(since))
                .query((rs, i) -> byHour.put(rs.getInt(1), rs.getDouble(2))).list();
        Integer days = jdbc.sql("""
                SELECT count(DISTINCT (h.hour AT TIME ZONE ?)::date) FROM reading_hour h
                JOIN variable_catalog c ON c.variable_id = h.variable_id
                WHERE h.space_id = ? AND c.code = ? AND h.hour >= ? AND h.n > 0
                """).param(zone.getId()).param(spaceId).param(variableCode).param(ReadingStore.utc(since)).query(Integer.class).single();
        return new HourlyProfile(byHour, days);
    }
}
