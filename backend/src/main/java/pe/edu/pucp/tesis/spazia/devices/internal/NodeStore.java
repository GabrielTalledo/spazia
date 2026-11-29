package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Acceso a datos del directorio de nodos (data-model §3.2, decisión 8 del lote): lectura con la asignación vigente y escrituras de alta,
 * estado y asignación. La asignación usa {@code node_assignment} con sus {@code EXCLUDE}; el espacio vigente sale de {@code valid @> now()}.
 */
@Component
class NodeStore {

    /** Nodo con su asignación vigente; {@code spaceId} y la ubicación son nulos si no está asignado. */
    record Row(UUID nodeId, String hardwareModel, boolean hasCamera, boolean emulated, String status, String linkState,
               String agentVersion, int configVersion, String modelVersion, Instant lastSeenAt, Instant createdAt, UUID spaceId,
               Double lat, Double lon, String displayName, String quarantineState, Integer queueDepth,
               Integer desiredConfigVersion, String mode, String modeSource, String fleetGroup, Instant decommissionedAt,
               Instant certNotAfter) {
    }

    private static final String SELECT = """
            SELECT n.node_id, n.hardware_model, n.has_camera, n.is_emulated, n.status, n.link_state, n.agent_version, n.config_version,
                   mv.version, n.last_seen_at, n.created_at, a.space_id, a.location_lat, a.location_lon, n.display_name,
                   n.quarantine_state,
                   (SELECT h.queue_depth FROM node_heartbeat h WHERE h.node_id = n.node_id ORDER BY h.ts DESC LIMIT 1),
                   n.updated_at, n.desired_config_version, n.mode, n.mode_source, n.fleet_group, n.decommissioned_at,
                   coalesce((SELECT c.not_after FROM node_certificate c WHERE c.node_id = n.node_id AND c.status = 'active'),
                            CASE WHEN n.status <> 'retired' THEN n.cert_not_after END)
            FROM node n
            LEFT JOIN node_assignment a ON a.node_id = n.node_id AND a.valid @> now()
            LEFT JOIN model_version mv ON mv.model_version_id = n.model_version_id
            """;

    private final JdbcClient jdbc;

    NodeStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Row> find(UUID nodeId) {
        return jdbc.sql(SELECT + " WHERE n.node_id = ?").param(nodeId).query((rs, i) -> row(rs)).optional();
    }

    /** Página por {@code (created_at, node_id)}; {@code operatorId} acota a los espacios activos asignados a esa persona. */
    List<Row> list(UUID spaceFilter, UUID operatorId, Cursor after, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE true");
        List<Object> params = new ArrayList<>();
        if (spaceFilter != null) {
            sql.append(" AND a.space_id = ?");
            params.add(spaceFilter);
        }
        if (operatorId != null) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM space_assignment sa JOIN space s ON s.space_id = sa.space_id
                                  WHERE sa.app_user_id = ? AND sa.space_id = a.space_id AND s.status = 'active')
                    """);
            params.add(operatorId);
        }
        if (after != null) {
            sql.append(" AND (n.created_at, n.node_id) > (?, ?)");
            params.add(utc(after.ts()));
            params.add(after.id());
        }
        sql.append(" ORDER BY n.created_at, n.node_id LIMIT ?");
        params.add(limit);
        return jdbc.sql(sql.toString()).params(params).query((rs, i) -> row(rs)).list();
    }

    /** Alta del nodo aprovisionado: {@code thing_name = node_id} (INV-06); el Thing lo crea el aprovisionamiento, no el núcleo. */
    UUID insert(String hardwareModel, boolean hasCamera, boolean emulated, String displayName) {
        UUID nodeId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version,
                                  display_name)
                VALUES (:id, :thing, :model, :camera, :emulated, 'provisioned', '', 0, :display)
                """)
                .param("id", nodeId).param("thing", nodeId.toString()).param("model", hardwareModel)
                .param("camera", hasCamera).param("emulated", emulated).param("display", displayName).update();
        return nodeId;
    }

    /** La versión que el nodo confirmó aplicada; al publicar una nueva vuelve a la anterior hasta que el nodo la reporte (R24). */
    void setConfigVersion(UUID nodeId, int version) {
        jdbc.sql("UPDATE node SET config_version = ? WHERE node_id = ?").param(version).param(nodeId).update();
    }

    /** La versión deseada que se publicó en el Shadow; con la reportada por el latido da {@code config_sync} sin otra consulta (IUI-F1-19). */
    void setDesiredConfigVersion(UUID nodeId, int version) {
        jdbc.sql("UPDATE node SET desired_config_version = ? WHERE node_id = ?").param(version).param(nodeId).update();
    }

    void updateDisplayName(UUID nodeId, String displayName) {
        jdbc.sql("UPDATE node SET display_name = ?, updated_at = now() WHERE node_id = ?").param(displayName).param(nodeId).update();
    }

    /** Cambia el estado de un nodo vigente; el retiro solo ocurre con la baja ({@code NodeDecommissionService}). */
    void updateStatus(UUID nodeId, String status) {
        jdbc.sql("UPDATE node SET status = ?, updated_at = now() WHERE node_id = ?").param(status).param(nodeId).update();
    }

    /** Grupo del despliegue por etapas: {@code canary} es la etapa 1 por omisión (SPEC-027 R8). */
    void updateFleetGroup(UUID nodeId, String group) {
        jdbc.sql("UPDATE node SET fleet_group = ?, updated_at = now() WHERE node_id = ?").param(group).param(nodeId).update();
    }

    /** Bloquea la fila del nodo durante la reasignación; falso si no existe. */
    boolean lock(UUID nodeId) {
        return !jdbc.sql("SELECT 1 FROM node WHERE node_id = ? FOR UPDATE").param(nodeId).query(Integer.class).list().isEmpty();
    }

    boolean spaceExists(UUID spaceId) {
        return jdbc.sql("SELECT count(*) FROM space WHERE space_id = ?").param(spaceId).query(Long.class).single() > 0;
    }

    /** Otro nodo ocupa hoy ese espacio (la restricción {@code EXCLUDE} lo impediría; se avisa antes con 409). */
    boolean spaceTakenByOther(UUID spaceId, UUID nodeId) {
        return jdbc.sql("SELECT count(*) FROM node_assignment WHERE space_id = ? AND node_id <> ? AND valid @> now()")
                .param(spaceId).param(nodeId).query(Long.class).single() > 0;
    }

    void closeAssignment(UUID nodeId) {
        jdbc.sql("UPDATE node_assignment SET valid = tstzrange(lower(valid), now(), '[)') WHERE node_id = ? AND valid @> now()")
                .param(nodeId).update();
    }

    void assign(UUID nodeId, UUID spaceId) {
        jdbc.sql("INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid) VALUES (?, ?, ?, tstzrange(now(), NULL, '[)'))")
                .param(UUID.randomUUID()).param(nodeId).param(spaceId).update();
    }

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        OffsetDateTime seen = rs.getObject(10, OffsetDateTime.class);
        return new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getInt(8), rs.getString(9), seen == null ? null : seen.toInstant(),
                rs.getObject(11, OffsetDateTime.class).toInstant(), rs.getObject(12, UUID.class),
                rs.getBigDecimal(13) == null ? null : rs.getDouble(13), rs.getBigDecimal(14) == null ? null : rs.getDouble(14),
                rs.getString(15), rs.getString(16), (Integer) rs.getObject(17), (Integer) rs.getObject(19), rs.getString(20),
                rs.getString(21), rs.getString(22), instant(rs.getObject(23, OffsetDateTime.class)),
                instant(rs.getObject(24, OffsetDateTime.class)));
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
