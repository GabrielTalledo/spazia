package pe.edu.pucp.tesis.spazia.devices.internal.quarantine;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.NodeQuarantineChanged;

/**
 * Huecos de CP-39 (SPEC-027 R17, INV-15): cada entrada o salida de cuarentena, automática o del {@code admin}, deja una fila de
 * auditoría con actor y motivo y publica {@link NodeQuarantineChanged}; la métrica {@code devices.quarantine.active} (nodos en
 * cuarentena o cortados) alimenta la alarma de CloudWatch {@code tesis-spazia-<env>-node-quarantine} (&gt; 0 durante 1 min, §2.5).
 * Se llama dentro de la transacción que cambia el estado: si esta se deshace, tampoco queda la auditoría.
 */
@Component
public class QuarantineLedger {

    /** Actor de las transiciones automáticas del guardián de tasa. */
    public static final String SYSTEM = "system";

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;

    QuarantineLedger(JdbcClient jdbc, AuditTrail audit, ApplicationEventPublisher events, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.events = events;
        Gauge.builder("devices.quarantine.active", this::active)
                .description("Nodos vigentes en cuarentena o cortados; la alarma de CloudWatch se dispara si es mayor que cero")
                .register(meters);
    }

    /** Registra la entrada ({@code state} = {@code quarantined} o {@code cut}); {@code actor} nulo = sistema. */
    public void entered(UUID nodeId, String state, String reason, UUID actor) {
        record(nodeId, true, state, reason, actor);
    }

    /** Registra la salida; {@code actor} nulo = sistema (salida automática tras la calma). */
    public void left(UUID nodeId, String previousState, String reason, UUID actor) {
        record(nodeId, false, previousState, reason, actor);
    }

    private void record(UUID nodeId, boolean entered, String state, String reason, UUID actor) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("state", state);
        detail.put("reason", reason);
        UUID space = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId)
                .query(UUID.class).optional().orElse(null);
        String action = entered ? "node.quarantine_entered" : "node.quarantine_left";
        if (actor == null) {
            audit.system(action, "node", nodeId, space, detail);
        } else {
            audit.user(action, "node", nodeId, space, actor, detail);
        }
        events.publishEvent(new NodeQuarantineChanged(nodeId, entered, actor == null ? SYSTEM : actor.toString()));
    }

    double active() {
        return jdbc.sql("SELECT count(*) FROM node WHERE quarantine_state IS NOT NULL AND status <> 'retired'")
                .query(Long.class).single();
    }
}
