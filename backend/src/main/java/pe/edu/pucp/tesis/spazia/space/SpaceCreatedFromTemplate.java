package pe.edu.pucp.tesis.spazia.space;

import java.util.UUID;

/**
 * Evento: se creó un espacio desde una plantilla (FE-81, SPEC-030 R6). Se publica dentro de la transacción de alta, así booking y
 * alerting copian la política y las reglas del perfil en esa misma transacción; si una copia falla, el alta entera se revierte.
 * {@code profileJson} es la copia de la versión usada: editar luego la plantilla no cambia el espacio.
 */
public record SpaceCreatedFromTemplate(UUID spaceId, UUID templateId, int templateVersion, String profileJson, UUID actorId) {
}
