package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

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

/**
 * Acceso a {@code ai_proposed_action} y a los límites de {@code ai_settings} (SPEC-028 §2.3, R16, R19, R20). Toda consulta filtra por
 * la persona que propuso: las propuestas ajenas no existen para nadie más (404, R15).
 */
@Component
class ProposalStore {

    /** Fila de la propuesta tal como está guardada. */
    record Row(UUID actionId, UUID userId, UUID spaceId, String toolId, String kind, String status, String params, String paramsHash,
               String summary, Instant createdAt, Instant expiresAt, Instant decidedAt, String resultKind, UUID resultRef,
               String failureCode) {
    }

    /** Límites vigentes: vida de la propuesta, pendientes por persona y confirmaciones diarias por rol. */
    record Limits(int ttlMinutes, int maxPending, int userDaily, int staffDaily) {
    }

    private static final String COLUMNS = "action_id, app_user_id, space_id, tool_id, kind, status, params::text, params_hash, "
            + "summary::text, created_at, expires_at, decided_at, result_kind, result_ref, failure_code";

    private final JdbcClient jdbc;

    ProposalStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Limits limits() {
        return jdbc.sql("SELECT proposal_ttl_minutes, max_pending_proposals, user_daily_confirmations, staff_daily_confirmations "
                + "FROM ai_settings WHERE ai_settings_id = 1").query((rs, i) -> new Limits(rs.getInt(1), rs.getInt(2), rs.getInt(3),
                rs.getInt(4))).optional().orElse(new Limits(10, 3, 5, 20));
    }

    void insert(UUID id, UUID userId, UUID conversationId, UUID spaceId, String toolId, String kind, String params, String hash,
                String summary, Instant now, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO ai_proposed_action (action_id, app_user_id, ai_conversation_id, space_id, tool_id, kind, status, params,
                                                params_hash, summary, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, 'pending', CAST(? AS jsonb), ?, CAST(? AS jsonb), ?, ?)
                """).params(id, userId, conversationId, spaceId, toolId, kind, params, hash, summary, utc(now), utc(expiresAt)).update();
    }

    /** Serializa, hasta el fin de la transacción, las cuotas de la persona: pendientes al proponer y diarias al confirmar (INV-15). */
    void lockPerson(UUID userId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param("ai_proposal|" + userId).query().singleRow();
    }

    /** Bytes del texto de {@code params} tal como lo mide su CHECK ({@code octet_length(params::text)}); el llamador descartó NUL. */
    int jsonbBytes(String json) {
        return jdbc.sql("SELECT octet_length(CAST(? AS jsonb)::text)").param(json).query(Integer.class).single();
    }

    int pending(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM ai_proposed_action WHERE app_user_id = ? AND status = 'pending'").param(userId)
                .query(Integer.class).single();
    }

    /** Decisiones con efecto intentado (confirmadas o fallidas) de la persona desde {@code since} (cuota diaria, R19). */
    int decidedSince(UUID userId, Instant since) {
        return jdbc.sql("SELECT count(*) FROM ai_proposed_action WHERE decided_by = ? AND status IN ('confirmed', 'failed') "
                + "AND decided_at >= ?").param(userId).param(utc(since)).query(Integer.class).single();
    }

    /** Vence las pendientes de la persona cuya vida terminó, o todas si {@code all} (interruptor apagado); devuelve las vencidas. */
    List<Row> expire(UUID userId, Instant now, boolean all) {
        return jdbc.sql("UPDATE ai_proposed_action SET status = 'expired', decided_at = ? WHERE app_user_id = ? AND status = 'pending' "
                        + (all ? "" : "AND expires_at <= ? ") + "RETURNING " + COLUMNS)
                .params(all ? List.of(utc(now), userId) : List.of(utc(now), userId, utc(now))).query(ProposalStore::row).list();
    }

    Optional<Row> find(UUID actionId, UUID userId, boolean lock) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ai_proposed_action WHERE action_id = ? AND app_user_id = ?"
                + (lock ? " FOR UPDATE" : "")).param(actionId).param(userId).query(ProposalStore::row).optional();
    }

    List<Row> page(UUID userId, String status, Instant beforeAt, UUID beforeId, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ai_proposed_action WHERE app_user_id = :u AND (CAST(:st AS text) IS NULL OR status = :st) "
                        + "AND (CAST(:at AS timestamptz) IS NULL OR (created_at, action_id) < (CAST(:at AS timestamptz), :id)) "
                        + "ORDER BY created_at DESC, action_id DESC LIMIT :n")
                .param("u", userId).param("st", status).param("at", utc(beforeAt)).param("id", beforeId).param("n", limit)
                .query(ProposalStore::row).list();
    }

    void decide(UUID actionId, String status, UUID decidedBy, Instant at, String resultKind, UUID resultRef, String failureCode) {
        jdbc.sql("UPDATE ai_proposed_action SET status = ?, decided_by = ?, decided_at = ?, result_kind = ?, result_ref = ?, "
                + "failure_code = ? WHERE action_id = ?").params(status, decidedBy, utc(at), resultKind, resultRef, failureCode, actionId)
                .update();
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), instant(rs, 10), instant(rs, 11),
                instant(rs, 12), rs.getString(13), rs.getObject(14, UUID.class), rs.getString(15));
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    static OffsetDateTime utc(Instant at) {
        return at == null ? null : OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
