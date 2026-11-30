package pe.edu.pucp.tesis.spazia.devices.internal;

import java.sql.SQLException;
import java.sql.Types;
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
 * Acceso a datos de {@code display_message} (FE-117, SD-04): mensajes manuales o programados en la pantalla de los nodos. Las
 * selecciones de vencidos usan {@code FOR UPDATE SKIP LOCKED} para que dos réplicas no emitan dos veces el mismo mensaje.
 */
@Component
class DisplayMessageStore {

    record Row(UUID id, UUID spaceId, UUID nodeId, String text, String severity, Instant startsAt, Instant endsAt, String status,
               String originKind, UUID originId, UUID lastCommandId, Instant createdAt, Instant cancelledAt, String style) {
    }

    private static final String SELECT = """
            SELECT display_message_id, space_id, node_id, text, severity, starts_at, ends_at, status, origin_kind, origin_id,
                   last_command_id, created_at, cancelled_at, style
            FROM display_message
            """;

    private final JdbcClient jdbc;

    DisplayMessageStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Row m) {
        jdbc.sql("""
                INSERT INTO display_message (display_message_id, space_id, node_id, text, severity, starts_at, ends_at, status,
                                             origin_kind, origin_id, created_at, style)
                VALUES (:id, :space, :node, :text, :severity, :starts, :ends, :status, :kind, :origin, :created, :style)
                """)
                .param("id", m.id()).param("space", m.spaceId()).param("node", m.nodeId(), Types.OTHER).param("text", m.text())
                .param("severity", m.severity()).param("starts", utc(m.startsAt())).param("ends", utc(m.endsAt()))
                .param("status", m.status()).param("kind", m.originKind()).param("origin", m.originId())
                .param("created", utc(m.createdAt())).param("style", m.style(), Types.VARCHAR).update();
    }

    Optional<Row> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE display_message_id = ?").param(id).query((rs, i) -> row(rs)).optional();
    }

    /** Página por {@code (starts_at, id)} descendente de un espacio. */
    List<Row> list(UUID spaceId, Cursor before, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE space_id = ?");
        List<Object> params = new ArrayList<>(List.of(spaceId));
        if (before != null) {
            sql.append(" AND (starts_at, display_message_id) < (?, ?)");
            params.add(utc(before.ts()));
            params.add(before.id());
        }
        sql.append(" ORDER BY starts_at DESC, display_message_id DESC LIMIT ?");
        params.add(limit);
        return jdbc.sql(sql.toString()).params(params).query((rs, i) -> row(rs)).list();
    }

    /** Programados cuyo inicio llegó, para emitirlos; bloquea las filas hasta el fin de la transacción. */
    List<Row> lockDue(Instant now, int limit) {
        return jdbc.sql(SELECT + " WHERE status = 'scheduled' AND starts_at <= :now ORDER BY starts_at LIMIT :limit FOR UPDATE SKIP LOCKED")
                .param("now", utc(now)).param("limit", limit).query((rs, i) -> row(rs)).list();
    }

    /** Fila bloqueada para cancelarla sin carrera con el barrido. */
    Optional<Row> lock(UUID id) {
        return jdbc.sql(SELECT + " WHERE display_message_id = ? FOR UPDATE").param(id).query((rs, i) -> row(rs)).optional();
    }

    void markActive(UUID id, UUID lastCommandId) {
        jdbc.sql("UPDATE display_message SET status = 'active', last_command_id = :last WHERE display_message_id = :id")
                .param("last", lastCommandId, Types.OTHER).param("id", id).update();
    }

    /** Pasa a {@code finished} los activos o programados cuya vigencia terminó; devuelve cuántos. */
    int finishEnded(Instant now) {
        return jdbc.sql("UPDATE display_message SET status = 'finished' WHERE status IN ('scheduled', 'active') AND ends_at <= ?")
                .param(utc(now)).update();
    }

    void cancel(UUID id, Instant now) {
        jdbc.sql("UPDATE display_message SET status = 'cancelled', cancelled_at = ? WHERE display_message_id = ?")
                .param(utc(now)).param(id).update();
    }

    /** Nodos asignados hoy al espacio (uno por espacio, D-04) para un mensaje sin nodo concreto. */
    List<UUID> nodesOf(UUID spaceId) {
        return jdbc.sql("""
                SELECT a.node_id FROM node_assignment a JOIN node n ON n.node_id = a.node_id
                WHERE a.space_id = ? AND a.valid @> now() AND n.status <> 'retired'
                """).param(spaceId).query(UUID.class).list();
    }

    private static Row row(java.sql.ResultSet rs) throws SQLException {
        return new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), instant(rs, 6), instant(rs, 7), rs.getString(8), rs.getString(9), rs.getObject(10, UUID.class),
                rs.getObject(11, UUID.class), instant(rs, 12), instant(rs, 13),
                rs.getString(14));
    }

    private static Instant instant(java.sql.ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
