package pe.edu.pucp.tesis.spazia.integration.internal;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bandeja de salida de webhooks (SPEC-022 R10, R11, R16; CloudEvents 1.0): arma el sobre estructurado con {@code id} determinista
 * por evento de dominio, para que un evento repetido no duplique la entrega, y lo encola para cada webhook activo suscrito.
 */
@Component
class WebhookOutbox {

    private static final String TYPE_PREFIX = "pe.edu.pucp.spazia.";

    private final WebhookStore store;
    private final FeatureSwitches switches;
    private final IntegrationSettings settings;
    private final JsonMapper json;
    private final Clock clock;

    WebhookOutbox(WebhookStore store, FeatureSwitches switches, IntegrationSettings settings, JsonMapper json, Clock clock) {
        this.store = store;
        this.switches = switches;
        this.settings = settings;
        this.json = json;
        this.clock = clock;
    }

    /** Id del evento: estable para el mismo hecho de dominio (tipo, recurso e instante). */
    static UUID eventId(String type, UUID resource, Instant at) {
        return UUID.nameUUIDFromBytes((type + "|" + resource + "|" + at).getBytes(StandardCharsets.UTF_8));
    }

    /** Encola el evento para los webhooks activos del espacio suscritos a su tipo; devuelve cuántas entregas nuevas creó. */
    int publish(UUID space, String type, UUID eventId, String subject, Instant time, Map<String, Object> data) {
        if (!switches.isEnabled(FeatureSwitch.WEBHOOKS)) {
            return 0;
        }
        String payload = envelope(space, type, eventId, subject, time, data);
        int created = 0;
        for (WebhookStore.Hook hook : store.subscribed(space, type)) {
            created += store.enqueue(space, hook.id(), eventId, type, payload, null, clock.instant()).isPresent() ? 1 : 0;
        }
        return created;
    }

    /** Entrega de prueba {@code webhook.ping}: siempre una fila nueva con su propio evento. */
    Optional<UUID> ping(UUID space, UUID webhook) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UUID eventId = UUID.randomUUID();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("webhook_id", webhook.toString());
        data.put("at", now.toString());
        String payload = envelope(space, "webhook.ping", eventId, "webhook", now, data);
        return store.enqueue(space, webhook, eventId, "webhook.ping", payload, null, clock.instant());
    }

    /** Reenvío manual: fila nueva enlazada a la original, con el mismo {@code event_id} y cuerpo. */
    UUID redeliver(WebhookStore.Delivery original) {
        return store.enqueue(original.spaceId(), original.webhookId(), original.eventId(), original.eventType(),
                original.payload(), original.id(), clock.instant()).orElseThrow();
    }

    private String envelope(UUID space, String type, UUID eventId, String subject, Instant time, Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("specversion", "1.0");
        e.put("id", eventId.toString());
        e.put("source", "/spazia/" + ("prod".equals(settings.environment()) ? "prod" : "dev") + "/spaces/" + space);
        e.put("type", TYPE_PREFIX + type + ".v1");
        e.put("time", time.truncatedTo(ChronoUnit.MICROS).toString());
        e.put("datacontenttype", "application/json");
        e.put("subject", subject.length() > 80 ? subject.substring(0, 80) : subject);
        e.put("data", data);
        return json.writeValueAsString(e);
    }
}
