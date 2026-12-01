package pe.edu.pucp.tesis.spazia.devices;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Nodos asignados hoy a unos espacios, para los Things de SensorThings (ADR-0031): identificador público opaco y número
 * correlativo; nunca el identificador, el nombre ni el certificado del dispositivo.
 */
public interface PublicNodeDirectory {

    /** Nodo visible por terceros: {@code number} cuenta desde 1 entre los espacios consultados (hay un nodo por espacio, 03 D-04). */
    record PublicNode(String publicId, UUID spaceId, int number) {
    }

    /** Nodos con asignación vigente en esos espacios, en orden de espacio. */
    List<PublicNode> assigned(Collection<UUID> spaceIds);
}
