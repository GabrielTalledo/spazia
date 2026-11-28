package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.devices.NodeEventLog;

/** Inserta en {@code node_event} los sucesos que genera el núcleo (FE-70): {@code msg_id} propio, porque no llegan del nodo. */
@Component
class JdbcNodeEventLog implements NodeEventLog {

    private final JdbcClient jdbc;

    JdbcNodeEventLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void driftSuspected(UUID nodeId, String payloadJson, Instant at) {
        jdbc.sql("""
                INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, payload, sent_at, received_at)
                VALUES (?, ?, ?, 'event', 'drift_suspected', ?::jsonb, ?, ?)
                """).param(UUID.randomUUID()).param(nodeId).param(UUID.randomUUID()).param(payloadJson).param(at.atOffset(ZoneOffset.UTC))
                .param(at.atOffset(ZoneOffset.UTC)).update();
    }
}
