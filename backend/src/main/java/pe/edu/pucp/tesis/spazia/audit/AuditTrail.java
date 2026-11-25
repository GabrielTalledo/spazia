package pe.edu.pucp.tesis.spazia.audit;

import java.util.Map;
import java.util.UUID;

/**
 * Puerta de escritura del registro de auditoría solo inserción (data-model §3.15, DLT-019): los demás módulos registran sus acciones
 * aquí y nunca escriben {@code audit_log} directamente. Se une a la transacción del llamador para que la acción y su registro se
 * confirmen juntos.
 */
public interface AuditTrail {

    /** Acción del propio sistema ({@code actor_kind = system}, sin actor), p. ej. el corte automático de un nodo (INV-15). */
    void system(String action, String entityType, UUID entityId, UUID spaceId, Map<String, Object> detail);

    /** Acción de una persona ({@code actor_kind = user}), p. ej. la cuarentena manual de un nodo (DLT-028). */
    void user(String action, String entityType, UUID entityId, UUID spaceId, UUID actorId, Map<String, Object> detail);
}
