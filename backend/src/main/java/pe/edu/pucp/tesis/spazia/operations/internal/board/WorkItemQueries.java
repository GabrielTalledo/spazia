package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.UserNames;

/**
 * Lecturas del tablero (FE-15): columnas ordenadas por prioridad y fecha límite (SPEC-029 R1), filtradas siempre por espacio, y la
 * ficha {@code WorkItemDetail} con sus enlaces resueltos.
 */
@Component
public class WorkItemQueries {

    private static final String ALERT_TITLE = """
            CASE WHEN r.source = 'node_silence' THEN 'Nodo sin señal'
                 WHEN v.code = 'temperature' THEN 'Alerta de temperatura'
                 WHEN v.code = 'relative_humidity' THEN 'Alerta de humedad'
                 WHEN v.code = 'uv_index' THEN 'Alerta de índice UV'
                 WHEN v.code = 'occupancy' THEN 'Alerta de ocupación'
                 ELSE 'Alerta del espacio' END""";
    private static final String ALERT_JOIN = " LEFT JOIN alert_rule r ON r.space_id = a.space_id AND r.alert_rule_id = a.alert_rule_id"
            + " LEFT JOIN variable_catalog v ON v.variable_id = r.variable_id";
    private static final String RANK = "CASE %s.priority WHEN 'high' THEN 0 WHEN 'medium' THEN 1 ELSE 2 END";

    /** Filtros del tablero; los nulos no filtran. {@code assignedTo} limita el ámbito a los espacios activos de ese operador. */
    record Filter(List<UUID> spaces, UUID assignedTo, String state, UUID assignee, String priority, String origin, LocalDate dueBefore,
                  UUID after, int limit) {
    }

    /** Ficha con lo que se resolvió en la misma consulta. */
    record Card(WorkItemRow row, String alertState, String alertTitle, String incidentCategory, String incidentStatus,
                int checksTotal, int checksDone) {
    }

    private final JdbcClient jdbc;
    private final UserNames names;

    WorkItemQueries(JdbcClient jdbc, UserNames names) {
        this.jdbc = jdbc;
        this.names = names;
    }

    /** Título humano de una alerta del espacio; vacío si la alerta no es de ese espacio. */
    public Optional<String> alertTitle(UUID spaceId, UUID alertId) {
        return jdbc.sql("SELECT " + ALERT_TITLE + " FROM alert a" + ALERT_JOIN + " WHERE a.space_id = ? AND a.alert_id = ?")
                .params(spaceId, alertId).query(String.class).optional();
    }

    List<Card> board(Filter f) {
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> where = new ArrayList<>();
        where.add(scope(f, params));
        add(where, params, "w.status = :state", "state", f.state());
        add(where, params, "w.assignee_id = :assignee", "assignee", f.assignee());
        add(where, params, "w.priority = :priority", "priority", f.priority());
        add(where, params, "w.due_on < :due", "due", f.dueBefore());
        if (f.origin() != null) {
            where.add(origin(f.origin()));
        }
        if (f.after() != null) {
            // El cursor señala la última ficha entregada: se sigue desde su clave de orden.
            where.add("(" + RANK.formatted("w") + ", COALESCE(w.due_on, 'infinity'::date), w.created_at, w.work_item_id) > (SELECT "
                    + RANK.formatted("c") + ", COALESCE(c.due_on, 'infinity'::date), c.created_at, c.work_item_id"
                    + " FROM work_item c WHERE c.work_item_id = :after)");
            params.put("after", f.after());
        }
        params.put("limit", f.limit());
        return cards(String.join(" AND ", where) + " ORDER BY " + RANK.formatted("w")
                + ", w.due_on ASC NULLS LAST, w.created_at, w.work_item_id LIMIT :limit", params);
    }

    Optional<Card> card(UUID spaceId, UUID workItemId) {
        return cards("w.space_id = :space AND w.work_item_id = :id", Map.of("space", spaceId, "id", workItemId)).stream().findFirst();
    }

    /** Fichas en forma {@code WorkItemDetail}, con los nombres de sus responsables. */
    List<Map<String, Object>> details(List<Card> cards) {
        Map<UUID, String> people = names.displayNames(cards.stream().map(c -> c.row().assigneeId()).filter(Objects::nonNull).toList());
        return cards.stream().map(c -> detail(c, people)).toList();
    }

    static Map<String, Object> person(UUID userId, Map<UUID, String> people) {
        return userId == null ? null : Map.of("app_user_id", userId, "display_name", people.getOrDefault(userId, "Persona dada de baja"));
    }

    private Map<String, Object> detail(Card c, Map<UUID, String> people) {
        WorkItemRow w = c.row();
        Map<String, Object> m = w.view();
        m.put("assignee", person(w.assigneeId(), people));
        m.put("alert", w.alertId() == null ? null
                : Map.of("alert_id", w.alertId(), "title", c.alertTitle(), "status", c.alertState()));
        m.put("incident", w.incidentId() == null ? null
                : Map.of("incident_id", w.incidentId(), "category", c.incidentCategory(), "status", c.incidentStatus()));
        m.put("checks_total", c.checksTotal());
        m.put("checks_done", c.checksDone());
        m.put("reminded_at", w.remindedAt() == null ? null : w.remindedAt().toString());
        m.put("escalated_at", w.escalatedAt() == null ? null : w.escalatedAt().toString());
        return m;
    }

    private List<Card> cards(String tail, Map<String, Object> params) {
        return jdbc.sql("SELECT w.*, a.state AS alert_state, " + ALERT_TITLE + " AS alert_title, i.category AS incident_category,"
                + " i.status AS incident_status,"
                + " (SELECT count(*) FROM work_item_check k WHERE k.work_item_id = w.work_item_id) AS checks_total,"
                + " (SELECT count(*) FROM work_item_check k WHERE k.work_item_id = w.work_item_id AND k.done) AS checks_done"
                + " FROM work_item w LEFT JOIN alert a ON a.space_id = w.space_id AND a.alert_id = w.alert_id" + ALERT_JOIN
                + " LEFT JOIN incident i ON i.space_id = w.space_id AND i.incident_id = w.incident_id WHERE " + tail)
                .params(params).query(WorkItemQueries::card).list();
    }

    private static Card card(ResultSet rs, int n) throws SQLException {
        return new Card(WorkItemRow.map(rs, n), rs.getString("alert_state"), rs.getString("alert_title"),
                rs.getString("incident_category"), rs.getString("incident_status"), rs.getInt("checks_total"), rs.getInt("checks_done"));
    }

    private static String scope(Filter f, Map<String, Object> params) {
        if (f.assignedTo() != null) {
            params.put("operator", f.assignedTo());
            return "w.space_id IN (SELECT sa.space_id FROM space_assignment sa JOIN space s ON s.space_id = sa.space_id"
                    + " WHERE sa.app_user_id = :operator AND s.status = 'active')";
        }
        if (f.spaces().isEmpty()) {
            return "w.space_id IN (SELECT space_id FROM space)";
        }
        params.put("spaces", f.spaces());
        return "w.space_id IN (:spaces)";
    }

    private static String origin(String origin) {
        return switch (origin) {
            case "incident" -> "w.incident_id IS NOT NULL";
            case "alert" -> "w.alert_id IS NOT NULL AND w.incident_id IS NULL";
            case "maintenance_plan" -> "w.source_task IS NOT NULL AND w.alert_id IS NULL AND w.incident_id IS NULL";
            default -> "w.source_task IS NULL AND w.alert_id IS NULL AND w.incident_id IS NULL";
        };
    }

    private static void add(List<String> where, Map<String, Object> params, String clause, String name, Object value) {
        if (value != null) {
            where.add(clause);
            params.put(name, value);
        }
    }
}
