package pe.edu.pucp.tesis.spazia.reporting.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Anomalías detectadas por reglas (SPEC-028 R1 a R3, FE-48): la API y la herramienta T-17 del asistente leen la misma lista
 * por este puerto, de modo que ambas coinciden en número, regla y referencia.
 */
public interface Anomalies {

    /** Anomalías del espacio en el rango de fechas locales; {@code variable} y {@code rule} nulos significan todas. */
    List<Anomaly> list(UUID spaceId, String variable, LocalDate from, LocalDate to, Rule rule, int limit);

    /** Episodio anómalo; {@code reference} es el valor contra el que se comparó (nulo si la regla es de rango físico). */
    record Anomaly(UUID anomalyId, UUID spaceId, String variable, Rule rule, Instant startsAt, Instant endsAt, double observed,
                   Double reference) {
    }

    /** Reglas: fuera de rango físico, salto brusco y desviación robusta (mediana y MAD). */
    enum Rule { OUT_OF_RANGE, SPIKE, ROBUST_DEVIATION }
}
