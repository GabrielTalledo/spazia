package pe.edu.pucp.tesis.spazia.audit.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/** Escribe las solicitudes de auditoría publicadas desde shared; corre síncrona, en la transacción del publicador (DLT-019). */
@Component
class AuditRequestListener {

    private final AuditTrail trail;

    AuditRequestListener(AuditTrail trail) {
        this.trail = trail;
    }

    @EventListener
    void on(AuditRequested e) {
        if (e.actorId() == null) {
            trail.system(e.action(), e.entityType(), e.entityId(), e.spaceId(), e.detail());
        } else {
            trail.user(e.action(), e.entityType(), e.entityId(), e.spaceId(), e.actorId(), e.detail());
        }
    }
}
