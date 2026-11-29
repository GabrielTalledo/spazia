package pe.edu.pucp.tesis.spazia.occupancy.internal.comparison;

/** Intervalo de puntaje de Wilson al 95 % para una proporción de aciertos (SPEC-028 R8, FE-71). */
final class Wilson {

    private static final double Z = 1.959964;

    record Interval(double low, double high) {
    }

    private Wilson() {
    }

    /** {@code n} debe ser mayor que cero. */
    static Interval of(int hits, int n) {
        double p = (double) hits / n;
        double z2 = Z * Z;
        double denominator = 1 + z2 / n;
        double centre = (p + z2 / (2 * n)) / denominator;
        double half = Z * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n)) / denominator;
        return new Interval(Math.max(0, centre - half), Math.min(1, centre + half));
    }
}
