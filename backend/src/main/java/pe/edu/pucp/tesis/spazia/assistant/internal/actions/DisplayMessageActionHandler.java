package pe.edu.pucp.tesis.spazia.assistant.internal.actions;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler;
import pe.edu.pucp.tesis.spazia.devices.api.DisplayMessages;

/**
 * Mostrar en pantalla el mensaje confirmado (T-21 {@code send_display_message}; SPEC-028 §2.2, R11, R15, FE-75, FE-117, INV-09,
 * INV-05): traduce los parámetros de {@code display_message} y delega en el puerto de devices, que autoriza y emite la orden.
 */
@Component
class DisplayMessageActionHandler implements ProposedActionHandler {

    private static final Set<String> FIELDS = Set.of("text", "severity", "ttl_s", "node_id");
    private static final Map<String, String> SEVERITIES = Map.of("info", "informativa", "warning", "de advertencia", "critical",
            "crítica");

    private final DisplayMessages displays;

    DisplayMessageActionHandler(DisplayMessages displays) {
        this.displays = displays;
    }

    @Override
    public ActionKind kind() {
        return ActionKind.DISPLAY_MESSAGE;
    }

    @Override
    public Preview preview(ActionRequest r) {
        DisplayMessages.Request message = read(r);
        try {
            int screens = displays.preview(r.actorId(), message);
            int s = message.ttlSeconds();
            String time = s % 60 == 0 ? s / 60 + " min" : s + " s";
            return new Preview("Mostrar en pantalla", "Texto: «" + message.text() + "»\nSe mostrará durante " + time + " en "
                    + screens + (screens == 1 ? " pantalla" : " pantallas") + " con prioridad " + SEVERITIES.get(message.severity())
                    + ".", -1);
        } catch (DisplayMessages.Refused e) {
            throw rejected(e);
        }
    }

    @Override
    public Outcome execute(ActionRequest r) {
        try {
            return new Outcome("display_message", displays.send(r.actorId(), read(r)));
        } catch (DisplayMessages.Refused e) {
            throw rejected(e);
        }
    }

    private static ActionRejected rejected(DisplayMessages.Refused e) {
        String code = switch (e.refusal()) {
            case FORBIDDEN -> "out_of_scope";
            case NODE_UNAVAILABLE -> "node_unavailable";
            case INVALID -> "policy_violation";
        };
        return new ActionRejected(code, e.getMessage());
    }

    /** {@code text}, {@code severity} y {@code ttl_s} son obligatorios (command.v1); sin {@code node_id}, todas las pantallas. */
    private static DisplayMessages.Request read(ActionRequest r) {
        Map<String, Object> p = r.params();
        if (!FIELDS.containsAll(p.keySet()) || !(p.get("text") instanceof String text) || text.isBlank()
                || !(p.get("severity") instanceof String severity) || !SEVERITIES.containsKey(severity)
                || !(p.get("ttl_s") instanceof Integer ttl)) {
            throw new ActionRejected("policy_violation", "Indica el texto, la prioridad y cuántos segundos se mostrará el mensaje.");
        }
        UUID node = null;
        if (p.get("node_id") != null) {
            try {
                node = UUID.fromString(String.valueOf(p.get("node_id")));
            } catch (IllegalArgumentException e) {
                throw new ActionRejected("node_unavailable", "La pantalla del espacio no está disponible.");
            }
        }
        return new DisplayMessages.Request(r.spaceId(), node, text.strip(), severity, null, ttl);
    }
}
