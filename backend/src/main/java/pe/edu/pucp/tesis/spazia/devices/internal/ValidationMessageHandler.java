package pe.edu.pucp.tesis.spazia.devices.internal;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.devices.RejectedMessageException;
import pe.edu.pucp.tesis.spazia.devices.ValidationResultReceived;

import java.util.UUID;

/**
 * Entrega cada parte de una captura de validación (INV-01, INV-06): solo se acepta la que responde a una orden
 * {@code run_validation_capture} de ese nodo y sesión. La publicación del evento queda en la misma transacción de la ingesta y quien lo
 * consume descarta la parte repetida, por lo que un reenvío no duplica filas (INV-02).
 */
@Component
class ValidationMessageHandler implements NodeMessageHandler {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    ValidationMessageHandler(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    @Override
    public String kind() {
        return "validation";
    }

    @Override
    public HandlerResult handle(NodeMessage m) {
        UUID command = UUID.fromString(m.body().path("command_id").asString());
        UUID session = UUID.fromString(m.body().path("session_id").asString());
        boolean own = jdbc.sql("""
                SELECT count(*) > 0 FROM command
                 WHERE command_id = :command AND node_id = :node AND kind = 'run_validation_capture' AND origin_id = :session
                """).param("command", command).param("node", m.nodeId()).param("session", session).query(Boolean.class).single();
        if (!own) {
            throw new RejectedMessageException(RejectReason.SCHEMA_INVALID, "la parte no responde a una captura pedida a este nodo");
        }
        events.publishEvent(new ValidationResultReceived(command, m.nodeId(), session, m.body().toString(), m.receivedAt()));
        return HandlerResult.created(1);
    }
}
