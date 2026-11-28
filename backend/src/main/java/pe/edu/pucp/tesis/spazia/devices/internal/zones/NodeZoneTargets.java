package pe.edu.pucp.tesis.spazia.devices.internal.zones;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.CountingStatus;
import pe.edu.pucp.tesis.spazia.space.ZoneTargets;

/** Respuesta de devices al puerto de space: el nodo debe estar asignado hoy al espacio y tener el conteo operativo. */
@Component
class NodeZoneTargets implements ZoneTargets {

    private final JdbcClient jdbc;
    private final CountingStatus status;

    NodeZoneTargets(JdbcClient jdbc, CountingStatus status) {
        this.jdbc = jdbc;
        this.status = status;
    }

    @Override
    public Target check(UUID spaceId, UUID nodeId) {
        boolean assigned = jdbc.sql("SELECT count(*) > 0 FROM node_assignment WHERE space_id = ? AND node_id = ? AND valid @> now()")
                .param(spaceId).param(nodeId).query(Boolean.class).single();
        if (!assigned) {
            return Target.UNKNOWN;
        }
        return status.isOperational(nodeId) ? Target.READY : Target.NO_COUNTING;
    }
}
