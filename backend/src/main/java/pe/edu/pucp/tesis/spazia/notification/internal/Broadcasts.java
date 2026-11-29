package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Envío a varias personas para boletines, encuestas y aprobaciones (FE-31, FE-34, FE-38): audiencia real calculada en el servidor
 * (FE-29), aviso en la plataforma y correo en la cola solo con consentimiento y tipo activo; el silencio nocturno de 22:00 a 07:00
 * aplaza el correo (DLT-015) y el presupuesto diario lo aplica el despachador. Ningún canal externo se llama aquí (INV-10).
 */
@Component
public class Broadcasts {

    private static final LocalTime QUIET_START = LocalTime.of(22, 0);
    private static final LocalTime QUIET_END = LocalTime.of(7, 0);

    /** Audiencia declarada; {@code from} y {@code to} solo en {@code reservation_range}. */
    public record Audience(String kind, Instant from, Instant to) {
    }

    /** Contenido de un envío; {@code sourceKind} y {@code sourceId} dan la deduplicación por persona y canal. */
    public record Content(UUID spaceId, String sourceKind, UUID sourceId, String template, String title, String body, String path) {
    }

    private final NoticeAudiences audiences;
    private final NotificationStore store;
    private final RecipientQueries recipients;
    private final SpaceDirectory spaces;
    private final JsonMapper json;

    Broadcasts(NoticeAudiences audiences, NotificationStore store, RecipientQueries recipients, SpaceDirectory spaces,
               JsonMapper json) {
        this.audiences = audiences;
        this.store = store;
        this.recipients = recipients;
        this.spaces = spaces;
        this.json = json;
    }

    /** Valida la audiencia de la petición; lanza {@link IllegalArgumentException} con el mensaje para la persona. */
    public static Audience parseAudience(JsonNode node) {
        try {
            NoticeAudiences.Audience a = NoticeInput.audience(node);
            return new Audience(a.kind(), a.from(), a.to());
        } catch (NoticeInput.Invalid e) {
            throw new IllegalArgumentException(e.issues().getFirst().message(), e);
        }
    }

    public Set<UUID> audience(UUID space, Audience audience, Instant now) {
        return audiences.resolve(space, new NoticeAudiences.Audience(audience.kind(), audience.from(), audience.to()), now).keySet();
    }

    /** Solo en la plataforma. */
    public void platform(Content content, Collection<UUID> people, Instant now) {
        String payload = payload(content);
        people.forEach(user -> insert(content, user, "platform", "sent", payload, now, now));
    }

    /** Plataforma y, a quien lo consiente, correo; en silencio nocturno el correo espera al fin de la ventana. */
    public void platformAndEmail(Content content, Collection<UUID> people, Instant now) {
        String payload = payload(content);
        Instant emailAt = QuietHours.deferUntil("low", true, QUIET_START, QUIET_END, now, zone(content.spaceId())).orElse(now);
        people.forEach(user -> {
            insert(content, user, "platform", "sent", payload, now, now);
            if (audiences.wantsEmail(user)) {
                insert(content, user, "email", "pending", payload, emailAt, now);
            }
        });
    }

    /**
     * Cola de Telegram para una alerta (FE-37, SPEC-026 R15): la deduplicación por alerta, persona y canal da un solo mensaje por
     * episodio. En el silencio nocturno la severidad baja o media espera a su fin; una alerta silenciada por su regla no se envía.
     */
    public void telegramAlert(AlertChanged alert, Collection<UUID> people, String text, Instant now) {
        Optional<Instant> defer = QuietHours.deferUntil(alert.severity(), true, QUIET_START, QUIET_END, now, zone(alert.spaceId()));
        if (defer.isEmpty() && alert.quiet() && !"high".equals(alert.severity())) {
            return;
        }
        String payload = json.writeValueAsString(Map.of("text", text));
        String stage = "escalated".equals(alert.change()) ? "escalation" : "initial";
        people.forEach(user -> store.insert(new NotificationStore.NewNotification(alert.spaceId(), "alert", alert.alertId(),
                alert.alertId(), user, null, stage, "telegram", "pending", defer.orElse(now), "alert_telegram", payload), now));
    }

    public ZoneId zone(UUID space) {
        return spaces.timezone(space);
    }

    public String spaceName(UUID space) {
        return recipients.spaceName(space);
    }

    public List<UUID> activeAdmins() {
        return recipients.activeAdmins();
    }

    private void insert(Content c, UUID user, String channel, String state, String payload, Instant next, Instant now) {
        store.insert(new NotificationStore.NewNotification(c.spaceId(), c.sourceKind(), c.sourceId(), null, user, null, "initial",
                channel, state, next, c.template(), payload), now);
    }

    private String payload(Content c) {
        String name = spaceName(c.spaceId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", c.title());
        m.put("body", c.body());
        m.put("detail", name + " · " + c.body());
        m.put("rows", List.of(List.of("Espacio", name)));
        m.put("paragraphs", List.of(c.body()));
        m.put("path", c.path());
        return json.writeValueAsString(m);
    }
}
