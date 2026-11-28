package pe.edu.pucp.tesis.spazia.reporting;

import java.math.BigDecimal;
import java.util.List;

/** Resultado de narrar (SPEC-020 §2.2); {@code denialCode} es nulo salvo con {@code BUDGET_EXHAUSTED}. */
public record Narration(Status status, List<Paragraph> paragraphs, int unverifiedCount, String model, String promptVersion,
                        boolean cached, BigDecimal costUsd, String denialCode) {

    public enum Status { OK, AI_DISABLED, AI_UNAVAILABLE, BUDGET_EXHAUSTED }

    public record Paragraph(String text, List<Figure> figures) {
    }

    /** {@code factId} es nulo si la cifra no se verificó. */
    public record Figure(String text, int start, int end, BigDecimal value, String factId, boolean verified) {
    }
}
