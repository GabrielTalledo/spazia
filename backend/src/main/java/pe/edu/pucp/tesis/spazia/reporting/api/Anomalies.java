package pe.edu.pucp.tesis.spazia.reporting.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Anomalías detectadas por reglas (SPEC-028 R1 a R3, FE-78): la API y la herramienta T-17 del asistente leen la misma lista
 * por este puerto, de modo que ambas coinciden en número, regla y referencia.
 */
public interface Anomalies {

    /**
     * Anomalías del espacio entre dos fechas locales, de la más reciente a la más antigua; {@code variable} nula significa todas y las
     * fechas nulas, los últimos 7 días. {@code total} cuenta todas las del rango, aunque {@code limit} recorte la lista.
     */
    AnomalyList find(UUID spaceId, String variable, LocalDate from, LocalDate to, int limit);

    record AnomalyList(List<Anomaly> items, int total) {
    }

    /** Episodio anómalo con los campos del contrato; {@code reference} es el valor contra el que se comparó. */
    record Anomaly(UUID anomalyId, UUID spaceId, String variable, String unit, Rule rule, String ruleLabel, Instant startedAt,
                   Instant endedAt, int minutes, double observed, Double reference, double threshold, String explanation) {
    }

    /** Reglas: valor imposible, salto brusco y desvío de la mediana de la hora de la semana. */
    enum Rule {
        IMPOSSIBLE_VALUE, ABRUPT_JUMP, HOUR_OF_WEEK_DEVIATION;

        /** Código del contrato y de la base de datos. */
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
