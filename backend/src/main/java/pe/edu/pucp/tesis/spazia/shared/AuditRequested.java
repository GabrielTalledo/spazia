package pe.edu.pucp.tesis.spazia.shared;

import java.util.Map;
import java.util.UUID;

/** Solicitud de registro de auditoría de una persona (DLT-019): los módulos que solo dependen de shared la publican y audit la escribe. */
public record AuditRequested(String action, String entityType, UUID entityId, UUID spaceId, UUID actorId, Map<String, Object> detail) {
}
