package pe.edu.pucp.tesis.spazia.shared;

import java.util.Set;
import java.util.UUID;

/**
 * Autorización por espacio en el servidor (INV-05, modules.md §1, DLT-037): decide, para el actor de la petición en curso, si una
 * operación con sus roles admitidos ({@code x-roles} del contrato) puede actuar sobre un espacio. {@code identity} la implementa.
 */
public interface SpaceAccessPolicy {

    /** Resultado: permitido, prohibido (403) o espacio no visible para el actor (404, DLT-037). */
    enum Decision { ALLOWED, FORBIDDEN, NOT_VISIBLE }

    Decision check(UUID spaceId, Set<String> allowedRoles);
}
