package pe.edu.pucp.tesis.spazia.space.internal;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.OpeningHours;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lee {@code space_variable}, {@code variable_catalog}, {@code space} y {@code zone} por la clave primaria (D-11, R17). */
@Component
class JdbcSpaceDirectory implements SpaceDirectory {

    private final JdbcClient jdbc;

    JdbcSpaceDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, EnabledVariable> enabledVariables(UUID spaceId) {
        Map<String, EnabledVariable> result = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT c.variable_id, c.code, c.valid_min, c.valid_max
                        FROM space_variable v JOIN variable_catalog c ON c.variable_id = v.variable_id
                        WHERE v.space_id = ? AND v.enabled
                        """)
                .param(spaceId)
                .query((rs, i) -> new EnabledVariable(rs.getShort(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4)))
                .list()
                .forEach(v -> result.put(v.code(), v));
        return result;
    }

    @Override
    public ZoneId timezone(UUID spaceId) {
        return jdbc.sql("SELECT timezone FROM space WHERE space_id = ?").param(spaceId)
                .query(String.class).optional().map(ZoneId::of).orElse(ZoneId.of("America/Lima"));
    }

    @Override
    public boolean zoneBelongs(UUID spaceId, UUID zoneId) {
        return jdbc.sql("SELECT count(*) FROM zone WHERE space_id = ? AND zone_id = ?").param(spaceId).param(zoneId)
                .query(Long.class).single() > 0;
    }

    @Override
    public String name(UUID spaceId) {
        return jdbc.sql("SELECT name FROM space WHERE space_id = ?").param(spaceId).query(String.class).single();
    }

    @Override
    public Optional<SpaceProfile> profile(UUID spaceId) {
        return jdbc.sql("SELECT capacity, occupancy_low, occupancy_high, occupancy_hysteresis, timezone, opening_hours::text "
                        + "FROM space WHERE space_id = ?")
                .param(spaceId)
                .query((rs, i) -> new SpaceProfile(rs.getInt(1), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4),
                        ZoneId.of(rs.getString(5)), hours(rs.getString(6))))
                .optional();
    }

    @Override
    public String variableUnit(short variableId) {
        return jdbc.sql("SELECT unit FROM variable_catalog WHERE variable_id = ?").param(variableId).query(String.class).single();
    }

    @Override
    public boolean isSensorVariable(String code) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM variable_catalog WHERE code = ? AND source = 'sensor')").param(code)
                .query(Boolean.class).single();
    }

    private static final String[] DAY_KEYS = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};

    /** {@code {"mon":[["08:00","22:00"]],…}}; un día sin clave está cerrado y {@code {}} es siempre cerrado. */
    static OpeningHours hours(String json) {
        JsonNode root = new JsonMapper().readTree(json);
        EnumMap<DayOfWeek, List<OpeningHours.Interval>> days = new EnumMap<>(DayOfWeek.class);
        for (int d = 0; d < 7; d++) {
            List<OpeningHours.Interval> intervals = new ArrayList<>();
            for (JsonNode pair : root.path(DAY_KEYS[d])) {
                intervals.add(new OpeningHours.Interval(time(pair.path(0).asString()), time(pair.path(1).asString())));
            }
            days.put(DayOfWeek.of(d + 1), intervals);
        }
        return new OpeningHours(days);
    }

    private static LocalTime time(String text) {
        return "24:00".equals(text) ? LocalTime.MAX : LocalTime.parse(text);
    }
}
