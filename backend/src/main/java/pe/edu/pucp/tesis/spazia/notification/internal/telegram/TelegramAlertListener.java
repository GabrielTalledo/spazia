package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.alerting.api.query.AlertQuery;
import pe.edu.pucp.tesis.spazia.notification.api.TelegramChannel;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.notification.internal.NotificationLinks;

/**
 * Alertas por Telegram (FE-37, SPEC-026 R15 y R16): a los operadores vinculados del espacio, con el título de la alerta, el nombre
 * del espacio, el procedimiento de la regla (CAMBIO-019) y un enlace; nunca datos personales. El mensaje va como texto plano, sin
 * marcado que interpretar. Solo deja el mensaje en la cola (INV-10).
 */
@Component
class TelegramAlertListener {

    private static final Map<String, String> SEVERITY = Map.of("low", "baja", "medium", "media", "high", "alta");

    private final TelegramChannel channel;
    private final TelegramLinkStore store;
    private final Broadcasts broadcasts;
    private final Clock clock;
    private final AlertQuery alerts;
    private final String origin;

    TelegramAlertListener(TelegramChannel channel, TelegramLinkStore store, Broadcasts broadcasts, Clock clock, AlertQuery alerts,
                          @Value("${spazia.security.allowed-origin:http://localhost:5173}") String origin) {
        this.channel = channel;
        this.store = store;
        this.broadcasts = broadcasts;
        this.clock = clock;
        this.alerts = alerts;
        this.origin = origin;
    }

    @ApplicationModuleListener
    void on(AlertChanged alert) {
        boolean opened = "opened".equals(alert.change());
        if (!opened && !"escalated".equals(alert.change()) || !channel.available()) {
            return;
        }
        List<UUID> operators = store.linkedOperators(alert.spaceId());
        if (operators.isEmpty()) {
            return;
        }
        String level = SEVERITY.getOrDefault(alert.severity(), alert.severity());
        String title = (opened ? "Alerta de severidad " : "Alerta sin atender de severidad ") + level;
        String text = title + "\nEspacio: " + broadcasts.spaceName(alert.spaceId())
                + procedure(alerts.procedure(alert.spaceId(), alert.alertRuleId())) + "\n" + origin
                + NotificationLinks.alertPath(alert.spaceId(), alert.alertId());
        broadcasts.telegramAlert(alert, operators, text, clock.instant());
    }

    private static String procedure(AlertQuery.Procedure p) {
        String steps = p.numberedSteps();
        return (steps.isEmpty() ? "" : "\nQué hacer:\n" + steps)
                + (p.consequence() == null ? "" : "\nSi no se atiende: " + p.consequence());
    }
}
