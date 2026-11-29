package pe.edu.pucp.tesis.spazia.devices.internal.fleet;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.NodeDecommissioned;

/**
 * Baja de un nodo (FE-53, SPEC-027 R1, RG-07): revoca y separa sus certificados, cierra la asignación conservando su historia y lo deja
 * {@code retired} sin vuelta atrás. Si el proveedor de IoT falla, nada cambia y la baja se puede repetir.
 */
@Service
public class NodeDecommissionService {

    private static final Logger LOG = LoggerFactory.getLogger(NodeDecommissionService.class);

    private final JdbcClient jdbc;
    private final NodeCertificateRevocation certificates;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    NodeDecommissionService(JdbcClient jdbc, NodeCertificateRevocation certificates, AuditTrail audit, ApplicationEventPublisher events,
                            Clock clock) {
        this.jdbc = jdbc;
        this.certificates = certificates;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public void decommission(UUID nodeId, String reason, UUID actorId) {
        String status = jdbc.sql("SELECT status FROM node WHERE node_id = ? FOR UPDATE").param(nodeId)
                .query(String.class).optional().orElseThrow(FleetError::notFound);
        if ("retired".equals(status)) {
            throw FleetError.conflict("node_retired");
        }
        UUID spaceId = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()").param(nodeId)
                .query(UUID.class).optional().orElse(null);
        int revoked = revoke(nodeId);
        jdbc.sql("UPDATE node_assignment SET valid = tstzrange(lower(valid), now(), '[)') WHERE node_id = ? AND valid @> now()")
                .param(nodeId).update();
        OffsetDateTime at = clock.instant().atOffset(ZoneOffset.UTC);
        // link_state nulo: un nodo dado de baja ya no emite transiciones de enlace.
        jdbc.sql("""
                UPDATE node SET status = 'retired', decommissioned_at = :at, decommission_reason = :reason, link_state = NULL,
                    updated_at = :at
                WHERE node_id = :node
                """).param("at", at).param("reason", reason).param("node", nodeId).update();
        audit.user("node.decommission", "node", nodeId, spaceId, actorId, Map.of("reason", reason, "revoked_certificates", revoked));
        events.publishEvent(new NodeDecommissioned(nodeId, spaceId));
    }

    private int revoke(UUID nodeId) {
        try {
            return certificates.revokeForDecommission(nodeId);
        } catch (FleetError e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("No se pudieron revocar los certificados del nodo {}", nodeId, e);
            throw FleetError.unavailable();
        }
    }
}
