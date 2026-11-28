package pe.edu.pucp.tesis.spazia.occupancy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Aforo agregado del espacio para la API pública (SPEC-022 R4, INV-03): suma de las zonas por hora o día local (media y máximo),
 * con el número de minutos válidos; sin datos, nulos.
 */
public interface PublicOccupancySeries {

    record HourPoint(Instant hour, Double mean, Double max, int n) {
    }

    record DayPoint(LocalDate day, Double mean, Double max, int n) {
    }

    /** Horas en {@code [from, to)}. */
    List<HourPoint> hourly(UUID spaceId, Instant from, Instant to);

    /** Días locales en {@code [from, to)}. */
    List<DayPoint> daily(UUID spaceId, LocalDate from, LocalDate to);
}
