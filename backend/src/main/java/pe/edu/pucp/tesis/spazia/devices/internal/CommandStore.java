package pe.edu.pucp.tesis.spazia.devices.internal;

import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Acceso a datos de {@code command} (data-model §3.2, R25, INV-08): alta, lectura con alcance, transiciones que nunca retroceden
 * ({@code UPDATE … WHERE state IN (predecesores)}) y selección de vencidas o por reenviar con {@code FOR UPDATE SKIP LOCKED} (AP-26).
 */
@Component
class CommandStore {

    /** Transiciones válidas del catálogo {@code command-catalog/1}: estado → estados a los que puede pasar. */
    static final Map<String, List<String>> NEXT = Map.of(
            "created", List.of("sent", "received", "expired"),
            "sent", List.of("received", "expired"),
            "received", List.of("executing", "succeeded", "failed", "expired"),
            "executing", List.of("succeeded", "failed", "expired"));
    static final List<String> OPEN = List.of("created", "sent", "received", "executing");
    static final List<String> FINAL = List.of("succeeded", "failed", "expired");

    record Row(UUID commandId, UUID nodeId, UUID spaceId, String kind, String commandClass, JsonNode params, String state, int attempts,
               Instant createdAt, Instant expiresAt, Instant sentAt, Instant finishedAt, String resultCode, String resultDetail) {
    }

    private static final String SELECT = """
            SELECT command_id, node_id, space_id, kind, class, params::text, state, attempts, created_at, expires_at, sent_at,
                   finished_at, result_code, result_detail
            FROM command
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    CommandStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void insert(UUID id, UUID nodeId, UUID spaceId, String kind, String commandClass, JsonNode params, String originKind, UUID origin,
                Instant now, Instant expires) {
        insert(id, nodeId, spaceId, kind, commandClass, params, originKind, origin, now, expires, null);
    }

    /** Alta con la sesión de mantenimiento a la que pertenece la orden (ADR-0025); {@code sessionId} nulo fuera de una sesión. */
    void insert(UUID id, UUID nodeId, UUID spaceId, String kind, String commandClass, JsonNode params, String originKind, UUID origin,
                Instant now, Instant expires, UUID sessionId) {
        jdbc.sql("""
                INSERT INTO command (command_id, node_id, space_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at,
                                     maintenance_session_id)
                VALUES (:id, :node, :space, :kind, :class, :params::jsonb, 'created', :originKind, :origin, :now, :expires, :session)
                """)
                .param("id", id).param("node", nodeId).param("space", spaceId, Types.OTHER).param("kind", kind)
                .param("class", commandClass).param("params", params.toString()).param("originKind", originKind).param("origin", origin)
                .param("now", utc(now)).param("expires", utc(expires)).param("session", sessionId, Types.OTHER).update();
    }

    /**
     * Guarda el resultado estructurado de un diagnóstico de sesión ya terminado en {@code succeeded} (SPEC-030 R11); la base
     * mide los 8 KiB como {@code jsonb::text}, igual que {@code ck_command_result}; uno mayor se descarta sin anular el acuse.
     */
    boolean saveResult(UUID commandId, JsonNode result) {
        return jdbc.sql("""
                UPDATE command SET result = :result::jsonb
                WHERE command_id = :id AND class = 'diagnostic' AND maintenance_session_id IS NOT NULL AND state = 'succeeded'
                  AND result IS NULL AND octet_length(CAST(:result AS jsonb)::text) <= 8192
                """).param("result", result.toString()).param("id", commandId).update() > 0;
    }

    /** Orden de una sesión de mantenimiento con su resultado (SPEC-030 §2.2, {@code listMaintenanceCommands}). */
    record SessionCommand(UUID commandId, String kind, String state, Instant createdAt, Instant finishedAt, String resultCode,
                          JsonNode result) {
    }

    /** Órdenes de la sesión por creación ascendente (índice {@code ix_command_maintenance_session}). */
    List<SessionCommand> listBySession(UUID sessionId) {
        return jdbc.sql("""
                SELECT command_id, kind, state, created_at, finished_at, result_code, result::text FROM command
                WHERE maintenance_session_id = ? ORDER BY created_at, command_id
                """).param(sessionId).query((rs, i) -> new SessionCommand(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getString(3), instant(rs, 4), instant(rs, 5), rs.getString(6),
                        rs.getString(7) == null ? null : json.readTree(rs.getString(7)))).list();
    }

    Optional<Row> find(UUID commandId) {
        return jdbc.sql(SELECT + " WHERE command_id = ?").param(commandId).query((rs, i) -> row(rs)).optional();
    }

    /** Página por {@code (created_at, command_id)} descendente de un nodo, con filtro opcional de estado. */
    List<Row> list(UUID nodeId, String state, Cursor before, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE node_id = ?");
        List<Object> params = new ArrayList<>(List.of(nodeId));
        if (state != null) {
            sql.append(" AND state = ?");
            params.add(state);
        }
        if (before != null) {
            sql.append(" AND (created_at, command_id) < (?, ?)");
            params.add(utc(before.ts()));
            params.add(before.id());
        }
        sql.append(" ORDER BY created_at DESC, command_id DESC LIMIT ?");
        params.add(limit);
        return jdbc.sql(sql.toString()).params(params).query((rs, i) -> row(rs)).list();
    }

    /** Pasa la orden a {@code target} solo si sigue en un predecesor válido; devuelve si cambió (nunca retrocede). */
    boolean transition(UUID commandId, String target, Instant now, String code, String detail) {
        List<String> predecessors = NEXT.entrySet().stream().filter(e -> e.getValue().contains(target)).map(Map.Entry::getKey).toList();
        boolean finished = FINAL.contains(target);
        return jdbc.sql("""
                UPDATE command SET state = :target, finished_at = CASE WHEN :finished THEN CAST(:now AS timestamptz) ELSE finished_at END,
                    result_code = CASE WHEN :finished THEN :code ELSE result_code END,
                    result_detail = CASE WHEN :finished THEN :detail ELSE result_detail END
                WHERE command_id = :id AND state IN (:preds)
                """)
                .param("target", target).param("finished", finished).param("now", utc(now)).param("code", code, Types.VARCHAR)
                .param("detail", detail, Types.VARCHAR).param("id", commandId).param("preds", predecessors).update() > 0;
    }

    /**
     * Registra el envío: {@code sent_at} es el del último envío y {@code attempts} cuenta los reenvíos (0 a 3, distinto de
     * {@code attempt}); un cuarto reenvío no se registra (INV-08, DLT-016).
     */
    boolean markSent(UUID commandId, Instant now, boolean resend) {
        return jdbc.sql("""
                UPDATE command SET state = CASE WHEN state = 'created' THEN 'sent' ELSE state END, sent_at = :now,
                    attempts = attempts + CASE WHEN :resend THEN 1 ELSE 0 END
                WHERE command_id = :id AND state IN ('created', 'sent') AND (NOT :resend OR attempts < 3)
                """).param("now", utc(now)).param("resend", resend).param("id", commandId).update() > 0;
    }

    /** Órdenes de la sesión que el nodo aún no recibió ({@code created} o {@code sent}), bloqueadas para vencerlas. */
    List<Row> lockPendingBySession(UUID sessionId) {
        return jdbc.sql(SELECT + " WHERE maintenance_session_id = :session AND state IN ('created', 'sent') FOR UPDATE")
                .param("session", sessionId).query((rs, i) -> row(rs)).list();
    }

    List<Row> lockExpired(Instant now, int limit) {
        return jdbc.sql(SELECT + " WHERE expires_at <= :now AND state IN (:open) ORDER BY expires_at LIMIT :limit FOR UPDATE SKIP LOCKED")
                .param("now", utc(now)).param("open", OPEN).param("limit", limit).query((rs, i) -> row(rs)).list();
    }

    /** Órdenes vigentes sin acuse {@code received}: nunca enviadas, o con la espera del reenvío cumplida (5, 15 y 30 s). */
    List<Row> lockResendable(Instant now, UUID nodeId, boolean ignoreWait, int limit) {
        String wait = ignoreWait ? "true" : """
                (state = 'created' OR sent_at + CASE attempts WHEN 0 THEN interval '5 seconds' WHEN 1 THEN interval '15 seconds'
                    ELSE interval '30 seconds' END <= :now)""";
        Map<String, Object> params = new HashMap<>();
        params.put("now", utc(now));
        params.put("limit", limit);
        if (nodeId != null) {
            params.put("node", nodeId);
        }
        // Los diagnósticos de sesión admiten un solo reenvío (command-catalog: diagnostic.max_resends = 1).
        return jdbc.sql(SELECT + " WHERE state IN ('created', 'sent') AND expires_at > :now AND (state = 'created' OR attempts < 3)"
                        + " AND (state = 'created' OR class <> 'diagnostic' OR attempts < 1) AND "
                        + wait + (nodeId == null ? "" : " AND node_id = :node") + " ORDER BY created_at LIMIT :limit FOR UPDATE SKIP LOCKED")
                .params(params).query((rs, i) -> row(rs)).list();
    }

    private Row row(java.sql.ResultSet rs) throws SQLException {
        return new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), json.readTree(rs.getString(6)), rs.getString(7), rs.getInt(8), instant(rs, 9), instant(rs, 10),
                instant(rs, 11), instant(rs, 12), rs.getString(13), rs.getString(14));
    }

    private static Instant instant(java.sql.ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
