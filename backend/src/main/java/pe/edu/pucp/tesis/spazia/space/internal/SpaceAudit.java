package pe.edu.pucp.tesis.spazia.space.internal;

import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/** Registra acciones de personas sobre espacios publicando un evento de shared, sin depender del módulo audit (modules.md §3). */
@Component
class SpaceAudit {

    private final ApplicationEventPublisher events;

    SpaceAudit(ApplicationEventPublisher events) {
        this.events = events;
    }

    void user(String action, String entityType, UUID entityId, UUID spaceId, UUID actorId, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, entityType, entityId, spaceId, actorId, detail));
    }
}
