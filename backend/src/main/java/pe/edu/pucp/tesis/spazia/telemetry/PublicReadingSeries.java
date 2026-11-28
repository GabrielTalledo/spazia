package pe.edu.pucp.tesis.spazia.telemetry;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Series agregadas de lecturas para la API pública (SPEC-022 R4, INV-03): solo horas y días consolidados, nunca filas crudas.
 * Un agregado sin datos válidos devuelve nulos, no cero.
 */
public interface PublicReadingSeries {

    record HourPoint(Instant hour, Double mean, Double min, Double max, int n) {
    }

    record DayPoint(LocalDate day, Double mean, Double min, Double max, int n) {
    }

    /** Horas en {@code [from, to)}. */
    List<HourPoint> hourly(UUID spaceId, short variableId, Instant from, Instant to);

    /** Días locales en {@code [from, to)}. */
    List<DayPoint> daily(UUID spaceId, short variableId, LocalDate from, LocalDate to);
}
