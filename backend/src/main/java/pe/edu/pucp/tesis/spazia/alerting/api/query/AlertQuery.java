package pe.edu.pucp.tesis.spazia.alerting.api.query;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Alertas de un espacio para el asistente (T-13) y procedimiento de respuesta de una regla para los avisos (CAMBIO-019). */
@Component
public class AlertQuery {

    private final JdbcClient jdbc;

    AlertQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Procedimiento vigente de una regla: pasos (uno por línea) y consecuencia de no atender; ambos pueden ser nulos. */
    public record Procedure(String responseSteps, String consequence) {

        public static final Procedure NONE = new Procedure(null, null);

        /** Viñeta o número que la persona ya escribió al inicio de un paso. */
        private static final Pattern MARKER = Pattern.compile("^(\\d{1,2}[.)]|[-*•])\\s+");

        /** Pasos como lista numerada, un paso por línea; vacío si la regla no los tiene. */
        public String numberedSteps() {
            if (responseSteps == null) {
                return "";
            }
            List<String> lines = responseSteps.lines().map(l -> MARKER.matcher(l.strip()).replaceFirst(""))
                    .filter(l -> !l.isBlank()).toList();
            return IntStream.range(0, lines.size()).mapToObj(i -> (i + 1) + ". " + lines.get(i)).collect(Collectors.joining("\n"));
        }
    }

    /** Procedimiento de la regla del espacio; {@link Procedure#NONE} si no hay regla. */
    public Procedure procedure(UUID spaceId, UUID alertRuleId) {
        if (alertRuleId == null) {
            return Procedure.NONE;
        }
        return jdbc.sql("SELECT response_steps, consequence FROM alert_rule WHERE space_id = ? AND alert_rule_id = ?")
                .param(spaceId).param(alertRuleId).query((rs, i) -> new Procedure(rs.getString(1), rs.getString(2)))
                .optional().orElse(Procedure.NONE);
    }

    /** Menor umbral de las reglas activas «por encima» del espacio, por identificador de variable (umbrales del análisis). */
    public Map<Short, Double> lowestAboveThresholds(UUID spaceId) {
        Map<Short, Double> out = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT variable_id, min(threshold_high) FROM alert_rule
                         WHERE space_id = ? AND enabled AND source = 'variable' AND operator = 'above' AND variable_id IS NOT NULL
                         GROUP BY variable_id""")
                .param(spaceId).query(rs -> {
                    out.put(rs.getShort(1), Math.round(rs.getDouble(2) * 1000.0) / 1000.0);
                });
        return out;
    }

    /** {@code state} puede ser nulo (todas). */
    public List<Map<String, Object>> alerts(UUID spaceId, Instant from, Instant to, String state) {
        return jdbc.sql("""
                        SELECT a.state, a.severity, a.opened_at, a.trigger_value, a.closed_at, r.response_steps, r.consequence
                        FROM alert a JOIN alert_rule r ON r.space_id = a.space_id AND r.alert_rule_id = a.alert_rule_id
                        WHERE a.space_id = ? AND a.opened_at >= ? AND a.opened_at < ? AND (?::text IS NULL OR a.state = ?)
                        ORDER BY a.opened_at DESC LIMIT 50""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to)).param(state).param(state)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("state", rs.getString(1));
                    m.put("severity", rs.getString(2));
                    m.put("opened_at", rs.getTimestamp(3).toInstant().toString());
                    m.put("trigger_value", rs.getObject(4));
                    m.put("closed_at", rs.getTimestamp(5) == null ? null : rs.getTimestamp(5).toInstant().toString());
                    // El procedimiento solo acompaña a lo que aún se puede atender: así la salida no crece con el historial.
                    if (!"closed".equals(rs.getString(1))) {
                        m.put("response_steps", rs.getString(6));
                        m.put("consequence", rs.getString(7));
                    }
                    return m;
                }).list();
    }
}
