package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.api.DisplayMessages;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;

/**
 * Puerto {@link DisplayMessages} (SPEC-028 §2.2, FE-117, INV-09, INV-05): la misma autorización, reglas y auditoría que
 * {@code createDisplayMessage}, para un mensaje que empieza al confirmarse la transacción de quien llama.
 */
@Component
class DisplayMessagesPort implements DisplayMessages {

    private static final Set<String> SEVERITIES = Set.of("info", "warning", "critical");

    private final DisplayMessageService messages;
    private final DisplayMessageStore store;
    private final NodeAccess access;
    private final SpaceAccessPolicy policy;
    private final AuditTrail audit;
    private final Clock clock;

    DisplayMessagesPort(DisplayMessageService messages, DisplayMessageStore store, NodeAccess access, SpaceAccessPolicy policy,
                        AuditTrail audit, Clock clock) {
        this.messages = messages;
        this.store = store;
        this.access = access;
        this.policy = policy;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public int preview(UUID actorId, Request r) {
        NodeAccess.Caller caller = access.caller();
        if (!actorId.equals(caller.userId()) || !NodeAccess.STAFF.contains(caller.role())
                || policy.check(r.spaceId(), NodeAccess.STAFF) != SpaceAccessPolicy.Decision.ALLOWED) {
            throw new Refused(Refusal.FORBIDDEN, "No tienes permiso para escribir en las pantallas de este espacio.");
        }
        String text = r.text() == null ? "" : r.text().strip();
        if (text.isEmpty() || text.length() > 140 || r.severity() == null || !SEVERITIES.contains(r.severity())) {
            throw new Refused(Refusal.INVALID, "El mensaje lleva un texto de 1 a 140 caracteres y una prioridad válida.");
        }
        if (r.style() != null && !DisplayMessageController.STYLES.contains(r.style())) {
            throw new Refused(Refusal.INVALID, "El tipo de mensaje no es válido.");
        }
        if (r.ttlSeconds() < DisplayMessageService.MIN_TTL_S || r.ttlSeconds() > DisplayMessageService.MAX_DURATION.toSeconds()) {
            throw new Refused(Refusal.INVALID, "Un mensaje se muestra entre 5 segundos y 1 hora.");
        }
        List<UUID> screens = store.nodesOf(r.spaceId());
        if (screens.isEmpty() || r.nodeId() != null && !screens.contains(r.nodeId())) {
            throw new Refused(Refusal.NODE_UNAVAILABLE, "La pantalla del espacio no está disponible.");
        }
        return r.nodeId() == null ? screens.size() : 1;
    }

    @Override
    @Transactional
    public UUID send(UUID actorId, Request r) {
        preview(actorId, r);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        DisplayMessageStore.Row m = messages.createOnCommit(r.spaceId(), r.nodeId(), r.text().strip(), r.severity(), r.style(),
                now.plusSeconds(r.ttlSeconds()), actorId);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("severity", m.severity());
        detail.put("style", m.style());
        detail.put("node_id", m.nodeId() == null ? null : m.nodeId().toString());
        detail.put("starts_at", m.startsAt().toString());
        detail.put("ends_at", m.endsAt().toString());
        audit.user("display_message.create", "display_message", m.id(), r.spaceId(), actorId, detail);
        return m.id();
    }
}
