package pe.edu.pucp.tesis.spazia.devices.api.query;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Estado de los nodos asignados a un espacio (T-16): sin certificados, claves, identificadores ni cargas de los eventos. */
@Component
public class NodeQuery {

    private final JdbcClient jdbc;

    NodeQuery(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> nodes(UUID spaceId) {
        return jdbc.sql("""
                        SELECT n.display_name, n.status, n.last_seen_at,
                               (SELECT max(h.ts) FROM node_heartbeat h WHERE h.node_id = n.node_id),
                               (SELECT e.kind FROM node_event e WHERE e.node_id = n.node_id ORDER BY e.received_at DESC LIMIT 1)
                        FROM node_assignment a JOIN node n ON n.node_id = a.node_id
                        WHERE a.space_id = ? AND a.valid @> now() ORDER BY n.display_name""")
                .param(spaceId)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("display_name", rs.getString(1));
                    m.put("status", rs.getString(2));
                    m.put("last_seen_at", rs.getTimestamp(3) == null ? null : rs.getTimestamp(3).toInstant().toString());
                    m.put("last_heartbeat_at", rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant().toString());
                    m.put("last_event_kind", rs.getString(5));
                    return m;
                }).list();
    }
}
