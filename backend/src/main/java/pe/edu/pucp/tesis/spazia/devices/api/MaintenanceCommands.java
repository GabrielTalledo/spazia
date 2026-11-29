package pe.edu.pucp.tesis.spazia.devices.api;

import java.util.UUID;

/**
 * Comandos acotados de una sesión de mantenimiento (SPEC-030, ADR-0025, DLT-019): solo los del catálogo de comandos, sin
 * consola ni túnel. operations lleva la sesión y su cuota; devices firma, envía y guarda el resultado en {@code command}.
 */
public interface MaintenanceCommands {

    /** Envía un comando del catálogo ligado a la sesión; devuelve el identificador del comando para seguir su resultado. */
    UUID send(UUID actorId, UUID nodeId, UUID maintenanceSessionId, String commandType, java.util.Map<String, Object> params);
}
