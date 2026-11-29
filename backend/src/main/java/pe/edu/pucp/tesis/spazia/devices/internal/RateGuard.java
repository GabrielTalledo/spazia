package pe.edu.pucp.tesis.spazia.devices.internal;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.NodeQuarantined;
import pe.edu.pucp.tesis.spazia.devices.internal.quarantine.QuarantineLedger;

/**
 * Cuarentena por tasa (INV-15, SPEC-006 R46, decisión 12 del lote). El reloj es el {@code received_at} del mensaje, no el del
 * consumidor, para que una cola atrasada tras una caída no parezca ráfaga. Corre en su propia transacción, antes de la del mensaje,
 * para que el rechazo {@code rate_limited} no deshaga la cuenta. Estado compartido entre réplicas en {@code rate_bucket}.
 */
@Component
class RateGuard {

    /** Fila que guarda el último exceso del nodo, para la salida automática [SUPUESTO]. */
    private static final String EXCESS = "/excess";
    private static final String FLEET = "fleet";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final DeviceGateway gateway;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final QuarantineLedger ledger;
    private final RateBuckets.Limit perNode;
    private final RateBuckets.Limit burst;
    private final RateBuckets.Limit fleetCuts;
    private final Duration calmBeforeRelease;
    private final Duration reorderTolerance;

    RateGuard(JdbcClient jdbc, TransactionTemplate transaction, DeviceGateway gateway, AuditTrail audit,
              ApplicationEventPublisher events, QuarantineLedger ledger, MeterRegistry registry,
              @Value("${spazia.ingest.rate.per-node-per-second:5}") double perNodeRate,
              @Value("${spazia.ingest.rate.burst-per-second:100}") double burstRate,
              @Value("${spazia.ingest.rate.burst-seconds:10}") double burstSeconds,
              @Value("${spazia.ingest.rate.release-after-s:60}") long releaseAfterSeconds,
              @Value("${spazia.ingest.rate.reorder-tolerance-s:120}") long reorderToleranceSeconds) {
        this.reorderTolerance = Duration.ofSeconds(reorderToleranceSeconds);
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.gateway = gateway;
        this.audit = audit;
        this.events = events;
        this.ledger = ledger;
        // Tope de 5 mensajes por segundo de received_at, contados sin importar el orden de entrega.
        this.perNode = new RateBuckets.Limit("node_msg", perNodeRate, perNodeRate);
        // Cubo de ráfaga: se rellena a la mitad de la tasa de corte y se vacía justo con 100 msg/s durante 10 s [SUPUESTO].
        this.burst = new RateBuckets.Limit("node_burst", burstRate * burstSeconds / 2, burstRate / 2);
        // A lo sumo 1 corte automático por hora en toda la flota.
        this.fleetCuts = new RateBuckets.Limit("node_burst", 1, 1.0 / 3600);
        this.calmBeforeRelease = Duration.ofSeconds(releaseAfterSeconds);
        Gauge.builder("ingest_quarantined_nodes", this::quarantinedNodes)
                .description("Nodos en cuarentena o cortados")
                .register(registry);
    }

    /** Cuenta el mensaje y decide si entra; {@code false} = descartar con {@code rate_limited}. Un nodo desconocido pasa. */
    boolean admit(UUID nodeId, Instant receivedAt) {
        Boolean admitted = transaction.execute(status -> decide(nodeId, receivedAt));
        return admitted == null || admitted;
    }

    private boolean decide(UUID nodeId, Instant at) {
        List<String> state = jdbc.sql("SELECT coalesce(quarantine_state, '') FROM node WHERE node_id = ? FOR UPDATE")
                .param(nodeId).query(String.class).list();
        if (state.isEmpty()) {
            return true;
        }
        String current = state.get(0);
        if (current.equals("cut")) {
            return false;
        }
        RateBuckets buckets = new RateBuckets(jdbc);
        boolean withinRate = buckets.countInSecond(perNode.scope(), nodeId.toString(), at, (int) perNode.capacity());
        boolean burstLeft = buckets.take(burst, nodeId.toString(), at, reorderTolerance);
        if (!burstLeft && buckets.take(fleetCuts, FLEET, at)) {
            cut(nodeId, at);
            return false;
        }
        if (withinRate) {
            if (current.equals("quarantined") && buckets.idleSince(perNode, nodeId + EXCESS, at, calmBeforeRelease)) {
                jdbc.sql("UPDATE node SET quarantine_state = NULL, quarantined_at = NULL WHERE node_id = ?").param(nodeId).update();
                ledger.left(nodeId, "quarantined", "rate_calm", null);
            }
            return true;
        }
        buckets.mark(perNode, nodeId + EXCESS, at);
        if (current.isEmpty()) {
            jdbc.sql("UPDATE node SET quarantine_state = 'quarantined', quarantined_at = ? WHERE node_id = ?")
                    .param(utc(at)).param(nodeId).update();
            events.publishEvent(new NodeQuarantined(nodeId, "quarantined", at));
            ledger.entered(nodeId, "quarantined", "rate_exceeded", null);
        }
        return false;
    }

    private void cut(UUID nodeId, Instant at) {
        jdbc.sql("UPDATE node SET quarantine_state = 'cut', quarantined_at = coalesce(quarantined_at, ?) WHERE node_id = ?")
                .param(utc(at)).param(nodeId).update();
        gateway.deactivateCertificate(nodeId);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reason", "rate_burst");
        detail.put("received_at", at.toString());
        audit.system("node.cut", "node", nodeId, null, detail);
        events.publishEvent(new NodeQuarantined(nodeId, "cut", at));
        ledger.entered(nodeId, "cut", "rate_burst", null);
    }

    private double quarantinedNodes() {
        return jdbc.sql("SELECT count(*) FROM node WHERE quarantine_state IS NOT NULL").query(Long.class).single();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
