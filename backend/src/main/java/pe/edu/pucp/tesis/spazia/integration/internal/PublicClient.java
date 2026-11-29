package pe.edu.pucp.tesis.spazia.integration.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Cliente autenticado por su clave en una petición a la API pública (SPEC-022 §2.4): alcances, cuota y espacios de su alcance,
 * ordenados para que la paginación sea estable. Lo fija el filtro de la clave como atributo de la petición.
 */
public record PublicClient(UUID apiClientId, Set<String> scopes, int quotaPerMinute, List<UUID> spaceIds) {

    public static final String ATTRIBUTE = "spazia.integration.public_client";

    public boolean covers(UUID spaceId) {
        return spaceIds.contains(spaceId);
    }
}
