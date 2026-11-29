package pe.edu.pucp.tesis.spazia.booking.internal;

import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.space.SpaceCreatedFromTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copia la política de reservas del perfil de la plantilla al espacio recién creado (FE-81, SPEC-030 R6). Corre en la transacción del
 * alta: una política que no pase {@link Policy#issues()} revierte el espacio entero. Desde aquí la política es del espacio.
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
        JsonNode p = json.readTree(e.profileJson()).get("booking_policy");
        Policy policy = new Policy(p.get("slot_minutes").asInt(), p.get("min_minutes").asInt(), p.get("max_minutes").asInt(),
                p.get("max_advance_days").asInt(), p.get("max_active_per_user").asInt(), p.get("cancel_deadline_minutes").asInt(),
                p.get("no_show_release_minutes").asInt(), p.get("waitlist_enabled").asBoolean(),
                p.path("max_per_day_per_user").asInt(1), p.path("check_in_required").asBoolean(false),
                p.path("waitlist_offer_minutes").asInt(30));
        if (!policy.issues().isEmpty()) {
            throw new IllegalStateException("La política de la plantilla no es válida: " + policy.issues());
        }
        store.savePolicy(e.spaceId(), policy);
        audit.user("booking_policy.set", "space", e.spaceId(), e.spaceId(), e.actorId(),
                Map.of("source", "template", "template_version", e.templateVersion()));
    }
}
