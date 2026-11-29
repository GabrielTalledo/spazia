package pe.edu.pucp.tesis.spazia.reporting.internal.uvi;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/**
 * Fuente externa del pronóstico horario de IUV (SPEC-028 R6 y R7, FE-49, DPR-066). Solo recibe coordenadas y fecha, nunca datos
 * personales.
 */
interface OfficialUviSource {

    /** Nombre que se muestra junto a la serie. */
    String name();

    /** {@code official} o {@code fallback}: un respaldo nunca se presenta como oficial. */
    String kind();

    /** IUV por hora local; falla si la fuente no responde, responde algo inválido o no cubre la fecha. */
    Map<Integer, Double> hourly(double latitude, double longitude, LocalDate date, ZoneId zone) throws IOException, InterruptedException;
}
