package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;

/** Valor vigente de una variable del espacio (CAMBIO-021); sin dato reciente, valor, nivel y hora son nulos (INV-03). */
public record CurrentCondition(String variable, Double value, String level, String category, Instant ts) {
}
