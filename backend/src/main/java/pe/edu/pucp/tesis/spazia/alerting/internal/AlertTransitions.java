package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertStore.AlertRow;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.LiveStateNotifier;
import tools.jackson.databind.json.JsonMapper;

/**
 * Efectos de cada cambio de estado de una alerta, en este orden y en la transacción del cambio: registro de auditoría, evento interno
 * para las notificaciones (F3) y aviso SSE {@code alert}. La alerta ya está guardada cuando se avisa (INV-10): el aviso por
 * {@code pg_notify} solo sale al confirmar y ningún canal externo es requisito de su visibilidad (DLT-015).
 */
@Component
class AlertTransitions {

    private static final LocalTime QUIET_START = LocalTime.of(22, 0);
    private static final LocalTime QUIET_END = LocalTime.of(7, 0);

    private final AlertStore store;
    private final AuditTrail audit;
    private final ApplicationEventPublisher events;
    private final LiveStateNotifier notifier;
    private final JsonMapper json;

    AlertTransitions(AlertStore store, AuditTrail audit, ApplicationEventPublisher events, LiveStateNotifier notifier,
                     JsonMapper json) {
        this.store = store;
        this.audit = audit;
        this.events = events;
        this.notifier = notifier;
        this.json = json;
    }

    /** Silencio nocturno por defecto (22:00 a 07:00 en la zona del espacio, DLT-015): la severidad alta nunca se silencia. */
    static boolean quietHours(String severity, Instant now, ZoneId zone) {
        if ("high".equals(severity)) {
            return false;
        }
        LocalTime t = now.atZone(zone).toLocalTime();
        return !t.isBefore(QUIET_START) || t.isBefore(QUIET_END);
    }

    /** Publica el cambio de una alerta ya guardada; {@code actor} nulo = acción del sistema. */
    void publish(UUID spaceId, UUID alertId, String change, UUID actor, boolean quiet, Instant now) {
        AlertRow row = store.byId(spaceId, alertId).orElseThrow();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("state", row.state());
        detail.put("severity", row.severity());
        String action = "alert." + change;
        if (actor == null) {
            audit.system(action, "alert", alertId, spaceId, detail);
        } else {
            audit.user(action, "alert", alertId, spaceId, actor, detail);
        }
        boolean silenced = row.silencedUntil() != null && now.isBefore(row.silencedUntil());
        events.publishEvent(new AlertChanged(alertId, spaceId, row.alertRuleId(), change, row.state(), row.severity(), now,
                quiet || silenced));
        notifier.alertChanged(spaceId, json.writeValueAsString(AlertViews.alert(row)));
    }
}
