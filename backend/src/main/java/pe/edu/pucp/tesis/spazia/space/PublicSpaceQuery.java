package pe.edu.pucp.tesis.spazia.space;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Ficha pública del espacio para la API de terceros (SPEC-022 R4): nombre, categoría, zona horaria, capacidad y centro aproximado
 * del contorno, sin datos internos. Es la única vía por la que {@code integration} conoce los espacios.
 */
public interface PublicSpaceQuery {

    /** Ficha pública; {@code latitude} y {@code longitude} son nulos si el espacio no tiene contorno. */
    record PublicSpaceCard(UUID spaceId, String name, String kind, String timezone, Double latitude, Double longitude,
                           Integer capacity) {
    }

    /** Espacios activos de {@code scope} en orden de {@code space_id}, después de {@code after} (exclusivo; puede ser nulo). */
    List<PublicSpaceCard> activeSpaces(Collection<UUID> scope, UUID after, int limit);

    Optional<PublicSpaceCard> card(UUID spaceId);

    boolean isActive(UUID spaceId);

    /** De entre los pedidos, los que existen y no están archivados. */
    Set<UUID> assignable(Collection<UUID> spaceIds);

    /** Variable del catálogo con su unidad, para la fachada SensorThings (SPEC-030 §2.1). */
    record CatalogVariable(String code, String unit) {
    }

    /** Espacios activos de {@code scope} con datos públicos habilitados, en orden de {@code space_id} (ADR-0026). */
    List<UUID> publicDataSpaces(Collection<UUID> scope);

    /** Catálogo de variables en orden de código. */
    List<CatalogVariable> variableCatalog();
}
