package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Traduce el nodo del tópico a su espacio vigente (INV-06, R18, 03 L2095): el nodo debe existir y no estar retirado, y el espacio
 * sale solo de {@code node_assignment} en el instante de recepción (AP-08).
 */
@Component
class NodeDirectory {

    /** Nodo conocido; {@code spaceId} es nulo si no tiene asignación vigente en el instante pedido. */
    record Resolved(UUID nodeId, UUID spaceId) {
    }

    private final JdbcClient jdbc;

    NodeDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Si el nodo existe y está dado de baja: sus mensajes se descartan con motivo propio (SPEC-027 R2). */
    boolean retired(UUID nodeId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM node WHERE node_id = ? AND status = 'retired')").param(nodeId)
                .query(Boolean.class).single();
    }

    /** Vacío si el nodo no existe o está retirado. */
    Optional<Resolved> resolve(UUID nodeId, Instant at) {
        return jdbc.sql("""
                        SELECT n.node_id, a.space_id
                        FROM node n
                        LEFT JOIN node_assignment a ON a.node_id = n.node_id AND a.valid @> ?::timestamptz
                        WHERE n.node_id = ? AND n.status <> 'retired'
                        """)
                .param(OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .param(nodeId)
                .query((rs, i) -> new Resolved(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
                .optional();
    }
}
