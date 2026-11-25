package pe.edu.pucp.tesis.spazia.occupancy.internal;

/**
 * Nivel de ocupación con histéresis (RF-14, R23): sin nivel previo rigen los umbrales a secas; con él, para subir hay que superar
 * el umbral más la banda y para bajar, quedar bajo el umbral menos la banda, de modo que un valor que oscila no cambie de nivel.
 */
final class OccupancyLevels {

    static final String LOW = "low";
    static final String MEDIUM = "medium";
    static final String HIGH = "high";

    record Thresholds(int capacity, double low, double high, double hysteresis) {
    }

    private OccupancyLevels() {
    }

    /** Nivel de un conteo no nulo, partiendo del nivel anterior de la zona ({@code null} si no hay). */
    static String next(String previous, int count, Thresholds t) {
        double ratio = (double) count / t.capacity();
        if (previous == null) {
            return ratio >= t.high() ? HIGH : ratio >= t.low() ? MEDIUM : LOW;
        }
        double h = t.hysteresis();
        return switch (previous) {
            case HIGH -> ratio < t.high() - h ? (ratio < t.low() - h ? LOW : MEDIUM) : HIGH;
            case LOW -> ratio > t.low() + h ? (ratio > t.high() + h ? HIGH : MEDIUM) : LOW;
            default -> ratio > t.high() + h ? HIGH : ratio < t.low() - h ? LOW : MEDIUM;
        };
    }
}
