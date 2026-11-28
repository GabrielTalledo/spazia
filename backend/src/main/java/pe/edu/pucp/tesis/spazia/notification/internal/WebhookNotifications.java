package pe.edu.pucp.tesis.spazia.notification.internal;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.integration.WebhookDisabled;
import tools.jackson.databind.json.JsonMapper;

/**
 * Aviso de plataforma a los administradores cuando un webhook se deshabilita por entregas fallidas seguidas (SPEC-022 R8). Corre
 * tras confirmarse el cambio en {@code integration}, que no conoce este módulo; cada deshabilitación tiene su propio origen.
 */
@Component
class WebhookNotifications {

    private final RecipientQueries recipients;
    private final NotificationStore store;
    private final JsonMapper json;
    private final Clock clock;

    WebhookNotifications(RecipientQueries recipients, NotificationStore store, JsonMapper json, Clock clock) {
        this.recipients = recipients;
        this.store = store;
        this.json = json;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void onDisabled(WebhookDisabled e) {
        UUID source = UUID.nameUUIDFromBytes((e.webhookId() + "|" + e.at()).getBytes(StandardCharsets.UTF_8));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "Webhook deshabilitado");
        m.put("body", "Un webhook del espacio se deshabilitó tras " + e.consecutiveFailures()
                + " entregas fallidas seguidas. Revisa su destino y vuelve a activarlo en Integraciones.");
        String payload = json.writeValueAsString(m);
        for (UUID admin : recipients.activeAdmins()) {
            store.insert(new NotificationStore.NewNotification(e.spaceId(), "system", source, null, admin, null, "initial",
                    "platform", "sent", clock.instant(), "webhook_disabled", payload), clock.instant());
        }
    }
}
