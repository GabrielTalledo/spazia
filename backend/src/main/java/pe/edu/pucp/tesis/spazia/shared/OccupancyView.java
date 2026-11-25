package pe.edu.pucp.tesis.spazia.shared;

import java.util.Optional;
import java.util.UUID;

/** Vista de la ocupación vigente que {@code occupancy} ofrece a {@code telemetry} sin crear una arista entre módulos (RF-14). */
public interface OccupancyView {

    /** Última captura de cada zona del espacio; vacío si nunca hubo una. */
    Optional<OccupancySnapshot> latest(UUID spaceId);
}
