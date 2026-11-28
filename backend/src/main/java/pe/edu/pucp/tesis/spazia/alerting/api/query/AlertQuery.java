package pe.edu.pucp.tesis.spazia.alerting.api.query;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Alertas de un espacio para el asistente (T-13). */
@Component
public class AlertQuery {

    private final JdbcClient jdbc;

    AlertQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code state} puede ser nulo (todas). */
    public List<Map<String, Object>> alerts(UUID spaceId, Instant from, Instant to, String state) {
        return jdbc.sql("""
                        SELECT state, severity, opened_at, trigger_value, closed_at FROM alert
                        WHERE space_id = ? AND opened_at >= ? AND opened_at < ? AND (?::text IS NULL OR state = ?)
                        ORDER BY opened_at DESC LIMIT 50""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to)).param(state).param(state)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("state", rs.getString(1));
                    m.put("severity", rs.getString(2));
                    m.put("opened_at", rs.getTimestamp(3).toInstant().toString());
                    m.put("trigger_value", rs.getObject(4));
                    m.put("closed_at", rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant().toString());
                    return m;
                }).list();
    }
}
