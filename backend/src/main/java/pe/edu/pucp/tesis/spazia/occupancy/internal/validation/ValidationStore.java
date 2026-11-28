package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Acceso a datos de campañas y sesiones de validación (FE-69). Toda consulta lleva {@code space_id} (SD-07, DLT-037). */
@Component
class ValidationStore {

    record Session(UUID sessionId, Instant startsAt, int durationS, String state, UUID commandId,
                   Map<String, Map<String, Object>> auto, Map<String, Integer> manual, Double mae, Double mape, Double coverage) {
    }

    record Campaign(UUID campaignId, UUID spaceId, UUID nodeId, String name, String state, UUID modelVersionId, int zonesVersion,
                    int everyS, UUID createdBy, Instant createdAt) {
    }

    private static final TypeReference<Map<String, Map<String, Object>>> AUTO = new TypeReference<>() { };
    private static final TypeReference<Map<String, Integer>> MANUAL = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ValidationStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    boolean nodeInSpace(UUID spaceId, UUID nodeId) {
        return jdbc.sql("SELECT count(*) > 0 FROM node_assignment WHERE node_id = ? AND space_id = ? AND valid @> now()")
                .param(nodeId).param(spaceId).query(Boolean.class).single();
    }

    Optional<UUID> modelOf(UUID nodeId) {
        return Optional.ofNullable(jdbc.sql("SELECT model_version_id FROM node WHERE node_id = ?").param(nodeId).query(UUID.class)
                .optional().orElse(null));
    }

    /** Etiqueta {@code nombre@versión} del modelo, o nulo si la campaña no lo registró. */
    String modelLabel(UUID modelVersionId) {
        return modelVersionId == null ? null : jdbc.sql("SELECT name || '@' || version FROM model_version WHERE model_version_id = ?")
                .param(modelVersionId).query(String.class).optional().orElse(null);
    }

    boolean hasOpenCampaign(UUID nodeId) {
        return jdbc.sql("SELECT count(*) > 0 FROM validation_campaign WHERE node_id = ? AND state IN ('planned', 'running')")
                .param(nodeId).query(Boolean.class).single();
    }

    void insertCampaign(Campaign c, List<Session> sessions) {
        jdbc.sql("""
                INSERT INTO validation_campaign (campaign_id, space_id, node_id, name, model_version_id, zones_version, every_s, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """).param(c.campaignId()).param(c.spaceId()).param(c.nodeId()).param(c.name()).param(c.modelVersionId())
                .param(c.zonesVersion()).param((short) c.everyS()).param(c.createdBy()).update();
        for (Session s : sessions) {
            jdbc.sql("""
                    INSERT INTO validation_session (session_id, space_id, campaign_id, starts_at, duration_s)
                    VALUES (?, ?, ?, ?, ?)
                    """).param(s.sessionId()).param(c.spaceId()).param(c.campaignId()).param(utc(s.startsAt())).param(s.durationS())
                    .update();
        }
    }

    List<Campaign> campaigns(UUID spaceId) {
        return jdbc.sql("SELECT * FROM validation_campaign WHERE space_id = ? ORDER BY created_at DESC LIMIT 100").param(spaceId)
                .query(ValidationStore::campaign).list();
    }

    Optional<Campaign> campaign(UUID spaceId, UUID campaignId) {
        return jdbc.sql("SELECT * FROM validation_campaign WHERE space_id = ? AND campaign_id = ?").param(spaceId).param(campaignId)
                .query(ValidationStore::campaign).optional();
    }

    List<Session> sessions(UUID spaceId, UUID campaignId) {
        return jdbc.sql("SELECT * FROM validation_session WHERE space_id = ? AND campaign_id = ? ORDER BY starts_at")
                .param(spaceId).param(campaignId).query(this::session).list();
    }

    Optional<Session> session(UUID spaceId, UUID campaignId, UUID sessionId) {
        return jdbc.sql("SELECT * FROM validation_session WHERE space_id = ? AND campaign_id = ? AND session_id = ?")
                .param(spaceId).param(campaignId).param(sessionId).query(this::session).optional();
    }

    /** Sesiones programadas cuyo inicio ya llegó, con su campaña abierta; la más antigua primero. */
    List<UUID> dueSessions(Instant now, int limit) {
        return jdbc.sql("""
                SELECT s.session_id FROM validation_session s JOIN validation_campaign c ON c.campaign_id = s.campaign_id
                WHERE s.state = 'scheduled' AND s.starts_at <= ? AND c.state IN ('planned', 'running')
                ORDER BY s.starts_at LIMIT ?
                """).param(utc(now)).param(limit).query(UUID.class).list();
    }

    Optional<Session> sessionById(UUID sessionId) {
        return jdbc.sql("SELECT * FROM validation_session WHERE session_id = ?").param(sessionId).query(this::session).optional();
    }

    Optional<Campaign> campaignOfSession(UUID sessionId) {
        return jdbc.sql("""
                SELECT c.* FROM validation_campaign c JOIN validation_session s ON s.campaign_id = c.campaign_id
                WHERE s.session_id = ?
                """).param(sessionId).query(ValidationStore::campaign).optional();
    }

    /** Pasa de {@code scheduled} a {@code sent} con su orden; devuelve falso si otra réplica ya la tomó. */
    boolean markSent(UUID sessionId, UUID commandId) {
        return jdbc.sql("UPDATE validation_session SET state = 'sent', command_id = ? WHERE session_id = ? AND state = 'scheduled'")
                .param(commandId).param(sessionId).update() == 1;
    }

    void setCampaignState(UUID campaignId, String state) {
        jdbc.sql("UPDATE validation_campaign SET state = ? WHERE campaign_id = ?").param(state).param(campaignId).update();
    }

    void expirePendingSessions(UUID campaignId) {
        jdbc.sql("UPDATE validation_session SET state = 'expired' WHERE campaign_id = ? AND state IN ('scheduled', 'sent')")
                .param(campaignId).update();
    }

    /** Guarda el resumen por zona y la puntuación (si ya hay conteo manual) y deja la sesión en {@code captured}. */
    boolean saveCapture(UUID sessionId, Map<String, Map<String, Object>> auto, ValidationScoring.Score score) {
        return jdbc.sql("""
                UPDATE validation_session SET state = 'captured', auto_counts = ?::jsonb, mae = ?, mape = ?, coverage = ?
                WHERE session_id = ? AND state IN ('sent', 'scheduled')
                """).param(json.writeValueAsString(auto)).param(dec(score.mae())).param(dec(score.mape())).param(dec(score.coverage()))
                .param(sessionId).update() == 1;
    }

    void saveManual(UUID sessionId, Map<String, Integer> manual, UUID actorId, ValidationScoring.Score score) {
        jdbc.sql("""
                UPDATE validation_session SET manual_counts = ?::jsonb, manual_by = ?, manual_at = now(), mae = ?, mape = ?, coverage = ?
                WHERE session_id = ?
                """).param(json.writeValueAsString(manual)).param(actorId).param(dec(score.mae())).param(dec(score.mape()))
                .param(dec(score.coverage())).param(sessionId).update();
    }

    /** Marca {@code expired} las sesiones enviadas cuya orden venció o falló sin resultado. */
    int expireUnanswered() {
        return jdbc.sql("""
                UPDATE validation_session s SET state = 'expired'
                FROM command c WHERE s.command_id = c.command_id AND s.state = 'sent' AND c.state IN ('expired', 'failed')
                """).update();
    }

    /** Completa las campañas abiertas sin sesiones pendientes. */
    int completeFinished() {
        return jdbc.sql("""
                UPDATE validation_campaign c SET state = 'completed'
                WHERE c.state IN ('planned', 'running') AND NOT EXISTS (
                    SELECT 1 FROM validation_session s WHERE s.campaign_id = c.campaign_id AND s.state IN ('scheduled', 'sent'))
                """).update();
    }

    private static BigDecimal dec(Double d) {
        return d == null ? null : BigDecimal.valueOf(d);
    }

    private static OffsetDateTime utc(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }

    private static Campaign campaign(ResultSet rs, int row) throws SQLException {
        return new Campaign(rs.getObject("campaign_id", UUID.class), rs.getObject("space_id", UUID.class),
                rs.getObject("node_id", UUID.class), rs.getString("name"), rs.getString("state"),
                rs.getObject("model_version_id", UUID.class), rs.getInt("zones_version"), rs.getInt("every_s"),
                rs.getObject("created_by", UUID.class), rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private Session session(ResultSet rs, int row) throws SQLException {
        String auto = rs.getString("auto_counts");
        String manual = rs.getString("manual_counts");
        return new Session(rs.getObject("session_id", UUID.class), rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                rs.getInt("duration_s"), rs.getString("state"), rs.getObject("command_id", UUID.class),
                auto == null ? null : json.readValue(auto, AUTO), manual == null ? null : json.readValue(manual, MANUAL),
                dbl(rs, "mae"), dbl(rs, "mape"), dbl(rs, "coverage"));
    }

    private static Double dbl(ResultSet rs, String column) throws SQLException {
        BigDecimal d = rs.getBigDecimal(column);
        return d == null ? null : d.doubleValue();
    }
}
