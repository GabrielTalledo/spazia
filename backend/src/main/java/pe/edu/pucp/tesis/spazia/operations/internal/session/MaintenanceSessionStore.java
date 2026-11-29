package pe.edu.pucp.tesis.spazia.operations.internal.session;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Acceso a {@code maintenance_session} (SPEC-030 §2.4, ADR-0025): alta con vencimiento fijo, reserva atómica de un comando
 * ({@code commands_used < 30} en el mismo {@code UPDATE}), cierre y vencimiento condicionados a {@code state = 'open'} para que dos
 * réplicas nunca cierren dos veces la misma sesión. El índice único parcial impide dos sesiones abiertas por nodo.
 */
@Component
class MaintenanceSessionStore {

    static final int MAX_COMMANDS = 30;

    record Row(UUID sessionId, UUID nodeId, UUID spaceId, String spaceName, UUID openedBy, String reason, Instant openedAt,
               Instant expiresAt, String state, Instant closedAt, int commandsUsed) {
    }

    private static final String SELECT = """
            SELECT m.session_id, m.node_id, m.space_id, s.name, m.opened_by, m.reason, m.opened_at, m.expires_at, m.state, m.closed_at,
                   m.commands_used
            FROM maintenance_session m JOIN space s ON s.space_id = m.space_id
            """;

    private final JdbcClient jdbc;

    MaintenanceSessionStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID nodeId, UUID spaceId, UUID actorId, String reason, Instant openedAt, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO maintenance_session (session_id, node_id, space_id, opened_by, reason, opened_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(id, nodeId, spaceId, actorId, reason, utc(openedAt), utc(expiresAt)).update();
    }

    Optional<Row> find(UUID sessionId) {
        return jdbc.sql(SELECT + " WHERE m.session_id = ?").param(sessionId).query((rs, i) -> row(rs)).optional();
    }

    /** Página del nodo por apertura descendente (índice {@code ix_maintenance_session_node}). */
    List<Row> listByNode(UUID nodeId, Cursor before, int limit) {
        if (before == null) {
            return jdbc.sql(SELECT + " WHERE m.node_id = ? ORDER BY m.opened_at DESC, m.session_id DESC LIMIT ?")
                    .params(nodeId, limit).query((rs, i) -> row(rs)).list();
        }
        return jdbc.sql(SELECT + " WHERE m.node_id = ? AND (m.opened_at, m.session_id) < (?, ?)"
                        + " ORDER BY m.opened_at DESC, m.session_id DESC LIMIT ?")
                .params(nodeId, utc(before.ts()), before.id(), limit).query((rs, i) -> row(rs)).list();
    }

    /** Sesiones abiertas cuyo plazo pasó, bloqueadas para vencerlas una sola vez ({@code SKIP LOCKED}); opcionalmente de un nodo. */
    List<Row> lockDue(Instant now, UUID nodeId, int limit) {
        return jdbc.sql(SELECT + " WHERE m.state = 'open' AND m.expires_at <= :now AND (CAST(:node AS uuid) IS NULL OR m.node_id = :node)"
                        + " ORDER BY m.expires_at LIMIT :limit FOR UPDATE OF m SKIP LOCKED")
                .param("now", utc(now)).param("node", nodeId, java.sql.Types.OTHER).param("limit", limit)
                .query((rs, i) -> row(rs)).list();
    }

    /** Vence la sesión; {@code closed_at} queda en su plazo (la sesión dejó de valer en ese instante). */
    boolean expire(UUID sessionId) {
        return jdbc.sql("UPDATE maintenance_session SET state = 'expired', closed_at = expires_at WHERE session_id = ? AND state = 'open'")
                .param(sessionId).update() > 0;
    }

    boolean close(UUID sessionId, UUID actorId, Instant now) {
        return jdbc.sql("""
                UPDATE maintenance_session SET state = 'closed', closed_at = ?, closed_by = ?
                WHERE session_id = ? AND state = 'open' AND expires_at > ?
                """).params(utc(now), actorId, sessionId, utc(now)).update() > 0;
    }

    /** Reserva un comando de la sesión si sigue abierta, vigente y bajo el tope; devuelve si lo reservó. */
    boolean reserve(UUID sessionId, Instant now) {
        return jdbc.sql("""
                UPDATE maintenance_session SET commands_used = commands_used + 1
                WHERE session_id = ? AND state = 'open' AND expires_at > ? AND commands_used < ?
                """).params(sessionId, utc(now), MAX_COMMANDS).update() > 0;
    }

    /** Devuelve la reserva de un comando que no llegó a enviarse. */
    void release(UUID sessionId) {
        jdbc.sql("UPDATE maintenance_session SET commands_used = commands_used - 1 WHERE session_id = ? AND commands_used > 0")
                .param(sessionId).update();
    }

    private static Row row(ResultSet rs) throws SQLException {
        return new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getObject(5, UUID.class), rs.getString(6), instant(rs, 7), instant(rs, 8), rs.getString(9), instant(rs, 10),
                rs.getInt(11));
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
