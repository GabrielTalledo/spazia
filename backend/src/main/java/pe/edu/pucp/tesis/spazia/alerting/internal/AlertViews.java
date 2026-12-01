package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertStore.AlertRow;

/** Cuerpos JSON del contrato ({@code Alert}, {@code AlertRule}, {@code RecipientRule}) con claves en inglés y nulos explícitos (INV-03). */
final class AlertViews {

    private AlertViews() {
    }

    static Map<String, Object> alert(AlertRow a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alert_id", a.alertId());
        m.put("space_id", a.spaceId());
        m.put("alert_rule_id", a.alertRuleId());
        m.put("state", a.state());
        m.put("severity", a.severity());
        m.put("opened_at", a.openedAt().toString());
        m.put("trigger_value", a.triggerValue());
        m.put("variable", a.variable());
        m.put("acknowledged_at", text(a.acknowledgedAt()));
        m.put("closed_at", text(a.closedAt()));
        m.put("silenced_until", text(a.silencedUntil()));
        m.put("escalated_at", text(a.escalatedAt()));
        m.put("response_steps", a.responseSteps());
        m.put("consequence", a.consequence());
        return m;
    }

    static Map<String, Object> rule(AlertRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alert_rule_id", r.alertRuleId());
        m.put("source", r.source());
        m.put("variable", r.variableCode());
        m.put("operator", r.operator());
        m.put("threshold_low", r.thresholdLow());
        m.put("threshold_high", r.thresholdHigh());
        m.put("hold_seconds", r.holdSeconds());
        m.put("hysteresis", r.hysteresis());
        m.put("severity", r.severity());
        m.put("escalation_minutes", r.escalationMinutes());
        m.put("enabled", r.enabled());
        m.put("local_alarm", r.localAlarm());
        m.put("response_steps", r.responseSteps());
        m.put("consequence", r.consequence());
        return m;
    }

    static Map<String, Object> recipient(RuleStore.RecipientRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("recipient_rule_id", r.recipientRuleId());
        m.put("stage", r.stage());
        m.put("min_severity", r.minSeverity());
        m.put("target_role", r.targetRole());
        m.put("channel", r.channel());
        m.put("quiet_start", r.quietStart());
        m.put("quiet_end", r.quietEnd());
        m.put("enabled", r.enabled());
        m.put("target_user_id", r.targetUserId());
        m.put("quiet_enabled", r.quietEnabled());
        return m;
    }

    private static String text(java.time.Instant i) {
        return i == null ? null : i.toString();
    }
}
