package pe.edu.pucp.tesis.spazia.reporting;

import java.util.List;

/**
 * Hallazgos, conclusiones y recomendaciones ya filtrados de una narración (FE-115): cada punto conserva los hechos en que se apoya;
 * {@code omittedCount} cuenta los que se descartaron por no poder comprobarse.
 */
public record Insights(List<Point> findings, List<Point> conclusions, List<Point> recommendations, int omittedCount) {

    public static final Insights NONE = new Insights(List.of(), List.of(), List.of(), 0);

    public record Point(String text, List<String> factIds) {
    }

    /** Sin puntos ni omisiones: no hay nada que guardar. */
    public boolean blank() {
        return findings.isEmpty() && conclusions.isEmpty() && recommendations.isEmpty() && omittedCount == 0;
    }
}
