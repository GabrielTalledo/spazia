package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;

/**
 * Guarda la presencia de IoT Core como indicio monótono en {@code node.presence_event} y {@code presence_at} (SPEC-006 R45, 03 L576):
 * un evento más antiguo no pisa al más nuevo y ningún estado de enlace cambia (eso decide el silencio de 660 s, R48).
 */
@Component
class PresenceHandler implements NodeMessageHandler {

    private final JdbcClient jdbc;

    PresenceHandler(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String kind() {
        return "presence";
    }

    @Override
    public HandlerResult handle(NodeMessage m) {
        Instant at = Instant.ofEpochMilli(m.body().path("timestamp").asLong());
        int rows = jdbc.sql("""
                        UPDATE node SET presence_event = :event, presence_at = :at, updated_at = now()
                        WHERE node_id = :node AND (presence_at IS NULL OR presence_at < :at)
                        """)
                .param("event", m.body().path("presence_event").asString())
                .param("at", HeartbeatHandler.utc(at)).param("node", m.nodeId()).update();
        return rows == 0 ? HandlerResult.duplicate() : HandlerResult.created(1);
    }
}
