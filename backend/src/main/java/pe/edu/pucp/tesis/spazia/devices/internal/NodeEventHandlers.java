package pe.edu.pucp.tesis.spazia.devices.internal;

import java.sql.Types;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;

/**
 * Registra {@code event} y {@code ack} en {@code node_event} con {@code uq_node_event_node_msg} (INV-02, R28, DLT-020): un mensaje
 * repetido deja una sola fila. Los efectos sobre órdenes son de LOTE-F1-06.
 */
final class NodeEventHandlers {

    private static final String INSERT = """
            INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, command_id, payload, sent_at, received_at,
                ts_skewed, traceparent)
            VALUES (gen_random_uuid(), :node, :msg, :type, :kind, :command, :payload::jsonb, :sent, :received, :skewed, :trace)
            ON CONFLICT (node_id, msg_id) DO NOTHING
            """;

    private NodeEventHandlers() {
    }

    @Component
    static class EventHandler implements NodeMessageHandler {
        private final JdbcClient jdbc;

        EventHandler(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Override
        public String kind() {
            return "event";
        }

        @Override
        public HandlerResult handle(NodeMessage m) {
            return register(jdbc, m, "event", m.body().path("code").asString(), null);
        }
    }

    @Component
    static class AckHandler implements NodeMessageHandler {
        private final JdbcClient jdbc;
        private final CommandService commands;

        AckHandler(JdbcClient jdbc, CommandService commands) {
            this.jdbc = jdbc;
            this.commands = commands;
        }

        @Override
        public String kind() {
            return "ack";
        }

        @Override
        public HandlerResult handle(NodeMessage m) {
            UUID commandId = UUID.fromString(m.body().path("command_id").asString());
            String state = m.body().path("state").asString();
            HandlerResult result = register(jdbc, m, "ack", state, commandId);
            if (result.created() > 0) {
                // Un acuse tardío o repetido no cambia la orden: la fila de node_event ya quedó guardada (R25, INV-08).
                commands.onAck(m.nodeId(), commandId, state, text(m.body().get("code")), text(m.body().get("detail")), m.receivedAt());
            }
            return result;
        }
    }

    private static String text(tools.jackson.databind.JsonNode n) {
        return n == null || n.isNull() ? null : n.asString();
    }

    private static HandlerResult register(JdbcClient jdbc, NodeMessage m, String type, String kind, UUID commandId) {
        int rows = jdbc.sql(INSERT)
                .param("node", m.nodeId()).param("msg", m.msgId()).param("type", type).param("kind", kind)
                .param("command", commandId, Types.OTHER).param("payload", m.body().toString())
                .param("sent", HeartbeatHandler.utc(m.sentAt())).param("received", HeartbeatHandler.utc(m.receivedAt()))
                .param("skewed", m.sentAtSkewed()).param("trace", m.traceparent(), Types.VARCHAR)
                .update();
        return rows == 0 ? HandlerResult.duplicate() : HandlerResult.created(1);
    }
}
