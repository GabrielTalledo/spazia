package pe.edu.pucp.tesis.spazia.booking.internal;

import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.space.SpaceCreatedFromTemplate;
import pe.edu.pucp.tesis.spazia.space.TemplateProfileRejected;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copia la política de reservas del perfil de la plantilla al espacio recién creado (FE-81, SPEC-030 R5 y R6). Corre en la transacción
 * del alta: {@link Policy#issues()} es la única fuente de límites y su rechazo revierte el alta con 422. Un perfil con
 * {@code reservable=false} no copia política y deja el espacio sin reservas hasta que se le fije una.
 */
@Component
class TemplatePolicyCopier {

    private final BookingStore store;
    private final AuditTrail audit;
    private final JsonMapper json;

    TemplatePolicyCopier(BookingStore store, AuditTrail audit, JsonMapper json) {
        this.store = store;
        this.audit = audit;
        this.json = json;
    }

    @EventListener
    void on(SpaceCreatedFromTemplate e) {
        JsonNode profile = json.readTree(e.profileJson());
        Map<String, Object> detail = Map.of("source", "template", "template_version", e.templateVersion());
        if (!profile.path("reservable").asBoolean(true)) {
            store.disableBooking(e.spaceId());
            audit.user("booking.disabled", "space", e.spaceId(), e.spaceId(), e.actorId(), detail);
            return;
        }
        JsonNode p = profile.get("booking_policy");
        Policy policy = new Policy(p.path("slot_minutes").asInt(), p.path("min_minutes").asInt(), p.path("max_minutes").asInt(),
                p.path("max_advance_days").asInt(), p.path("max_active_per_user").asInt(), p.path("cancel_deadline_minutes").asInt(),
                p.path("no_show_release_minutes").asInt(), p.path("waitlist_enabled").asBoolean(),
                p.path("max_per_day_per_user").asInt(1), p.path("check_in_required").asBoolean(false),
                p.path("waitlist_offer_minutes").asInt(30));
        if (!policy.issues().isEmpty()) {
            var first = policy.issues().getFirst();
            throw new TemplateProfileRejected("profile.booking_policy." + first.field(),
                    "La política de la plantilla no cumple los límites vigentes: " + first.message());
        }
        store.savePolicy(e.spaceId(), policy);
        audit.user("booking_policy.set", "space", e.spaceId(), e.spaceId(), e.actorId(), detail);
    }
}
