package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.occupancy.api.query.OccupancyQuery;

/**
 * Ocupación medida del espacio en una ventana (IND-18, R14, INV-03), leída por la interfaz pública {@code occupancy :: query}
 * (DPR-088): booking no consulta las tablas de occupancy. Una cifra por minuto con captura válida, suma de zonas.
 */
@Component
public class OccupancyCaptures {

    private final OccupancyQuery occupancy;

    OccupancyCaptures(OccupancyQuery occupancy) {
        this.occupancy = occupancy;
    }

    /** Ocupación del espacio por minuto con captura válida en {@code [from, to]}, en orden temporal; vacía si no hay medición. */
    public List<Integer> spaceCounts(UUID spaceId, Instant from, Instant to) {
        return occupancy.spaceCountsPerMinute(spaceId, from, to);
    }
}
