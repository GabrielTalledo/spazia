package pe.edu.pucp.tesis.spazia.space;

import java.util.Optional;
import java.util.UUID;

/**
 * Consulta geométrica del polígono del espacio para otros módulos (FE-104, DLT-035): {@code devices} la usa para rechazar una
 * ubicación de nodo que cae lejos del espacio sin leer la tabla {@code space}.
 */
public interface SpaceGeometry {

    /** Distancia máxima, en metros, a la que un nodo puede quedar fuera del polígono y seguir «junto» a él. */
    double NEAR_METERS = 50.0;

    /**
     * Distancia en metros del punto al polígono del espacio: 0 si está dentro; vacío si el espacio no existe o no tiene polígono.
     */
    Optional<Double> distanceToBoundaryMeters(UUID spaceId, double lat, double lon);

    /** Verdadero si el punto está dentro del polígono o a {@link #NEAR_METERS} o menos; verdadero también si aún no hay polígono. */
    default boolean isInsideOrNear(UUID spaceId, double lat, double lon) {
        return distanceToBoundaryMeters(spaceId, lat, lon).map(d -> d <= NEAR_METERS).orElse(true);
    }
}
