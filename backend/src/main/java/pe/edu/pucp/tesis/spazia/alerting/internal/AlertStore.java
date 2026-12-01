package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/** Acceso a {@code alert} y {@code alert_rule} del propio módulo: AP-09 (alertas activas por espacio) y AP-10 (una abierta por regla). */
@Component
class AlertStore {

    /** Alerta con los datos de su regla que la interfaz y la máquina necesitan. */
    record AlertRow(UUID alertId, UUID spaceId, UUID alertRuleId, String state, String severity, Instant openedAt, Double triggerValue,
                    Instant acknowledgedAt, Instant closingSince, Instant closedAt, Instant silencedUntil, Instant escalatedAt,
                    String variable, int escalationMinutes, String responseSteps, String consequence) {

        AlertLifecycle.Snapshot snapshot() {
            return new AlertLifecycle.Snapshot(state, closingSince, silencedUntil, escalatedAt, openedAt, escalationMinutes);
        }
    }

    private static final String SELECT = """
            SELECT a.alert_id, a.space_id, a.alert_rule_id, a.state, a.severity, a.opened_at, a.trigger_value, a.acknowledged_at,
                   a.closing_since, a.closed_at, a.silenced_until, a.escalated_at, c.code, r.escalation_minutes, r.response_steps,
                   r.consequence
            FROM alert a JOIN alert_rule r ON r.space_id = a.space_id AND r.alert_rule_id = a.alert_rule_id
            LEFT JOIN variable_catalog c ON c.variable_id = r.variable_id
            """;

    private final JdbcClient jdbc;

    AlertStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static OffsetDateTime utc(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static Double real(ResultSet rs, int col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static AlertRow map(ResultSet rs, int i) throws SQLException {
        return new AlertRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4),
                rs.getString(5), instant(rs, 6), real(rs, 7), instant(rs, 8), instant(rs, 9), instant(rs, 10), instant(rs, 11),
                instant(rs, 12), rs.getString(13), rs.getInt(14), rs.getString(15), rs.getString(16));
    }

    /** La alerta no cerrada de la regla, bloqueada hasta el final de la transacción (INV-11). */
    Optional<AlertRow> activeLocked(UUID spaceId, UUID ruleId) {
        return jdbc.sql(SELECT + " WHERE a.space_id = ? AND a.alert_rule_id = ? AND a.state <> 'closed' FOR UPDATE OF a")
                .param(spaceId).param(ruleId).query(AlertStore::map).optional();
    }

    /** Alerta del espacio por identificador, bloqueada para cambiarla. */
    Optional<AlertRow> byIdLocked(UUID spaceId, UUID alertId) {
        return jdbc.sql(SELECT + " WHERE a.space_id = ? AND a.alert_id = ? FOR UPDATE OF a").param(spaceId).param(alertId)
                .query(AlertStore::map).optional();
    }

    Optional<AlertRow> byId(UUID spaceId, UUID alertId) {
        return jdbc.sql(SELECT + " WHERE a.space_id = ? AND a.alert_id = ?").param(spaceId).param(alertId).query(AlertStore::map)
                .optional();
    }

    /** Página por cursor {@code (opened_at, alert_id)} descendente (AP-09); {@code state} nulo = todas, {@code active} = no cerradas. */
    List<AlertRow> page(UUID spaceId, String state, Cursor after, int limit) {
        String stateFilter = state == null ? "" : "active".equals(state) ? " AND a.state <> 'closed'" : " AND a.state = :state";
        String cursor = after == null ? "" : " AND (a.opened_at, a.alert_id) < (:ts, :id)";
        JdbcClient.StatementSpec spec = jdbc.sql(SELECT + " WHERE a.space_id = :space" + stateFilter + cursor
                + " ORDER BY a.opened_at DESC, a.alert_id DESC LIMIT :limit").param("space", spaceId).param("limit", limit);
        if (state != null && !"active".equals(state)) {
            spec = spec.param("state", state);
        }
        if (after != null) {
            spec = spec.param("ts", utc(after.ts())).param("id", after.id());
        }
        return spec.query(AlertStore::map).list();
    }

    /** Inserta la alerta si no hay otra abierta de la regla; falso si el índice único la rechazó (INV-11, AP-10). */
    boolean insertIfNoneOpen(UUID alertId, AlertRule rule, Instant openedAt, Double triggerValue) {
        return jdbc.sql("""
                INSERT INTO alert (alert_id, space_id, alert_rule_id, state, severity, opened_at, trigger_value)
                VALUES (?, ?, ?, 'open', ?, ?, ?)
                ON CONFLICT (space_id, alert_rule_id) WHERE state <> 'closed' DO NOTHING
                """).param(alertId).param(rule.spaceId()).param(rule.alertRuleId()).param(rule.severity()).param(utc(openedAt))
                .param(new SqlParameterValue(java.sql.Types.REAL, triggerValue)).update() == 1;
    }

    void update(UUID alertId, String state, Instant closingSince, Instant closedAt, Instant now) {
        jdbc.sql("UPDATE alert SET state = ?, closing_since = ?, closed_at = ?, updated_at = ? WHERE alert_id = ?").param(state)
                .param(new SqlParameterValue(java.sql.Types.TIMESTAMP_WITH_TIMEZONE, utc(closingSince))).param(new SqlParameterValue(java.sql.Types.TIMESTAMP_WITH_TIMEZONE, utc(closedAt)))
                .param(utc(now)).param(alertId).update();
    }

    void acknowledge(UUID alertId, UUID by, Instant now) {
        jdbc.sql("UPDATE alert SET state = 'acknowledged', acknowledged_at = ?, acknowledged_by = ?, closing_since = NULL, updated_at = ? "
                + "WHERE alert_id = ?").param(utc(now)).param(by).param(utc(now)).param(alertId).update();
    }

    void silence(UUID alertId, Instant until, Instant now) {
        jdbc.sql("UPDATE alert SET silenced_until = ?, updated_at = ? WHERE alert_id = ?").param(utc(until)).param(utc(now))
                .param(alertId).update();
    }

    void escalate(UUID alertId, Instant now) {
        jdbc.sql("UPDATE alert SET escalated_at = ?, updated_at = ? WHERE alert_id = ?").param(utc(now)).param(utc(now)).param(alertId)
                .update();
    }

    /** Espacios con alguna regla habilitada: los que la evaluación periódica recorre. */
    List<UUID> spacesWithRules() {
        return jdbc.sql("SELECT DISTINCT space_id FROM alert_rule WHERE enabled").query(UUID.class).list();
    }
}
