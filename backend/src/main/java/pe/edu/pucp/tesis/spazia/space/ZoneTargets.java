package pe.edu.pucp.tesis.spazia.space;

import java.util.UUID;

/**
 * Puerto que define space y que implementa devices (inversión de dependencia, ADR-0024 P1): dice si un nodo puede recibir zonas antes
 * de publicar una versión, sin que space dependa de devices. {@code UNKNOWN} = el nodo no está asignado al espacio (404, DLT-037 c);
 * {@code NO_COUNTING} = está asignado pero sin conteo operativo (409); {@code READY} = acepta zonas.
 */
public interface ZoneTargets {

    enum Target { UNKNOWN, NO_COUNTING, READY }

    Target check(UUID spaceId, UUID nodeId);
}
