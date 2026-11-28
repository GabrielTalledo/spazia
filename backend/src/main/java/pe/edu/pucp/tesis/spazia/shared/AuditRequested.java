package pe.edu.pucp.tesis.spazia.shared;

import java.util.Map;
import java.util.UUID;

/**
 * Solicitud de registro de auditoría (DLT-019): los módulos que no dependen de audit la publican y audit la escribe. Sin
 * {@code actorId}, la acción es del propio sistema.
 */
public record AuditRequested(String action, String entityType, UUID entityId, UUID spaceId, UUID actorId, Map<String, Object> detail) {
}
