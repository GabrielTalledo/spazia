package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Acceso a {@code alert_rule} y {@code recipient_rule} (FE-43, FE-108); el código de la variable se resuelve con el catálogo del espacio. */
@Component
class RuleStore {

    /** Regla de destinatarios (RF-13, FE-108): por rol o, con {@code targetUserId}, a una persona con ese rol. */
    record RecipientRule(UUID recipientRuleId, String stage, String minSeverity, String targetRole, String channel, String quietStart,
                         String quietEnd, boolean enabled, String targetUserId, boolean quietEnabled) {
    }

    private static final String SELECT = """
            SELECT r.alert_rule_id, r.space_id, r.source, c.code, r.operator, r.threshold_low, r.threshold_high, r.hold_seconds,
                   r.hysteresis, r.severity, r.escalation_minutes, r.enabled, r.occupancy_ratio, r.local_alarm, r.response_steps,
                   r.consequence
            FROM alert_rule r LEFT JOIN variable_catalog c ON c.variable_id = r.variable_id
            """;

    private final JdbcClient jdbc;

    RuleStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Double real(ResultSet rs, int col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static AlertRule map(ResultSet rs, int i) throws SQLException {
        return new AlertRule(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                rs.getString(5), real(rs, 6), real(rs, 7), rs.getInt(8), rs.getDouble(9), rs.getString(10), rs.getInt(11),
                rs.getBoolean(12), real(rs, 13), rs.getString(14), rs.getString(15), rs.getString(16));
    }

    List<AlertRule> forSpace(UUID spaceId) {
        return jdbc.sql(SELECT + " WHERE r.space_id = ? ORDER BY r.created_at, r.alert_rule_id").param(spaceId).query(RuleStore::map).list();
    }

    List<AlertRule> enabledForSpace(UUID spaceId) {
        return forSpace(spaceId).stream().filter(AlertRule::enabled).toList();
    }

    Optional<AlertRule> find(UUID spaceId, UUID ruleId) {
        return jdbc.sql(SELECT + " WHERE r.space_id = ? AND r.alert_rule_id = ?").param(spaceId).param(ruleId).query(RuleStore::map)
                .optional();
    }

    /** Variable habilitada del espacio por código; vacío si el espacio no la mide. */
    Optional<Short> enabledVariableId(UUID spaceId, String code) {
        return jdbc.sql("""
                SELECT v.variable_id FROM space_variable v JOIN variable_catalog c ON c.variable_id = v.variable_id
                WHERE v.space_id = ? AND c.code = ? AND v.enabled
                """).param(spaceId).param(code).query(Short.class).optional();
    }

    void insert(AlertRule r, Short variableId) {
        jdbc.sql("""
                INSERT INTO alert_rule (alert_rule_id, space_id, source, variable_id, operator, threshold_low, threshold_high,
                    hold_seconds, hysteresis, severity, escalation_minutes, enabled, occupancy_ratio, local_alarm, response_steps,
                    consequence)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).param(r.alertRuleId()).param(r.spaceId()).param(r.source()).param(new SqlParameterValue(java.sql.Types.SMALLINT, variableId)).param(r.operator())
                .param(new SqlParameterValue(java.sql.Types.REAL, r.thresholdLow())).param(new SqlParameterValue(java.sql.Types.REAL, r.thresholdHigh())).param(r.holdSeconds())
                .param((float) r.hysteresis()).param(r.severity()).param((short) r.escalationMinutes()).param(r.enabled())
                .param(new SqlParameterValue(java.sql.Types.REAL, r.occupancyRatio())).param(r.localAlarm())
                .param(r.responseSteps()).param(r.consequence()).update();
    }

    void update(AlertRule r, Short variableId) {
        jdbc.sql("""
                UPDATE alert_rule SET source = ?, variable_id = ?, operator = ?, threshold_low = ?, threshold_high = ?, hold_seconds = ?,
                    hysteresis = ?, severity = ?, escalation_minutes = ?, enabled = ?, occupancy_ratio = ?, local_alarm = ?, response_steps = ?,
                    consequence = ?, updated_at = now()
                WHERE alert_rule_id = ? AND space_id = ?
                """).param(r.source()).param(new SqlParameterValue(java.sql.Types.SMALLINT, variableId)).param(r.operator()).param(new SqlParameterValue(java.sql.Types.REAL, r.thresholdLow()))
                .param(new SqlParameterValue(java.sql.Types.REAL, r.thresholdHigh())).param(r.holdSeconds()).param((float) r.hysteresis()).param(r.severity())
                .param((short) r.escalationMinutes()).param(r.enabled()).param(new SqlParameterValue(java.sql.Types.REAL, r.occupancyRatio()))
                .param(r.localAlarm()).param(r.responseSteps()).param(r.consequence())
                .param(r.alertRuleId()).param(r.spaceId()).update();
    }

    private static RecipientRule recipient(ResultSet rs, int i) throws SQLException {
        return new RecipientRule(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getBoolean(8), rs.getString(9), rs.getBoolean(10));
    }

    private static final String RECIPIENT = """
            SELECT recipient_rule_id, stage, min_severity, target_role, channel, to_char(quiet_start, 'HH24:MI'),
                   to_char(quiet_end, 'HH24:MI'), enabled, target_user_id, quiet_enabled FROM recipient_rule
            """;

    List<RecipientRule> recipientsForSpace(UUID spaceId) {
        return jdbc.sql(RECIPIENT + " WHERE space_id = ? ORDER BY created_at, recipient_rule_id").param(spaceId).query(RuleStore::recipient)
                .list();
    }

    Optional<RecipientRule> findRecipient(UUID spaceId, UUID id) {
        return jdbc.sql(RECIPIENT + " WHERE space_id = ? AND recipient_rule_id = ?").param(spaceId).param(id).query(RuleStore::recipient)
                .optional();
    }

    /**
     * La persona tiene el rol y acceso al espacio, con el mismo criterio con que {@code notification} la resuelve; {@code app_user} y
     * {@code space_assignment} se leen en solo consulta (deuda declarada en SPEC-016 §5).
     */
    boolean eligiblePerson(UUID spaceId, UUID userId, String role) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM app_user u WHERE u.app_user_id = ? AND u.role = ? AND u.status <> 'disabled'
                    AND (u.role = 'admin' OR EXISTS (SELECT 1 FROM space_assignment sa
                                                      WHERE sa.app_user_id = u.app_user_id AND sa.space_id = ?)))
                """).param(userId).param(role).param(spaceId).query(Boolean.class).single();
    }

    void insertRecipient(UUID spaceId, RecipientRule r) {
        jdbc.sql("""
                INSERT INTO recipient_rule (recipient_rule_id, space_id, stage, min_severity, target_role, channel, quiet_start, quiet_end,
                    enabled, target_user_id, quiet_enabled)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS time), CAST(? AS time), ?, CAST(? AS uuid), ?)
                """).param(r.recipientRuleId()).param(spaceId).param(r.stage()).param(r.minSeverity()).param(r.targetRole())
                .param(r.channel()).param(r.quietStart()).param(r.quietEnd()).param(r.enabled()).param(r.targetUserId())
                .param(r.quietEnabled()).update();
    }

    void updateRecipient(UUID spaceId, RecipientRule r) {
        jdbc.sql("""
                UPDATE recipient_rule SET stage = ?, min_severity = ?, target_role = ?, channel = ?, quiet_start = CAST(? AS time),
                    quiet_end = CAST(? AS time), enabled = ?, target_user_id = CAST(? AS uuid), quiet_enabled = ?
                WHERE recipient_rule_id = ? AND space_id = ?
                """).param(r.stage()).param(r.minSeverity()).param(r.targetRole()).param(r.channel()).param(r.quietStart())
                .param(r.quietEnd()).param(r.enabled()).param(r.targetUserId()).param(r.quietEnabled()).param(r.recipientRuleId())
                .param(spaceId).update();
    }
}
