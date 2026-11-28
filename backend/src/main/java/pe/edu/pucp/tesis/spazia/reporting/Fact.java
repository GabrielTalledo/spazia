package pe.edu.pucp.tesis.spazia.reporting;

import java.math.BigDecimal;

/** Hecho determinista para narrar (SPEC-020 §2.2): {@code value} es nulo si es texto; {@code text} es nulo si es número y no es confiable. */
public record Fact(String factId, String label, BigDecimal value, String unit, String text) {
}
