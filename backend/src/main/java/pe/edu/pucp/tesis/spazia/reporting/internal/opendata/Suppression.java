package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

/**
 * Supresión de celdas pequeñas (FE-90, ADR-0029, SPEC-030 R18): regla pura y única, aplicada en {@code reporting} para que ninguna
 * ruta pueda saltarla.
 */
final class Suppression {

    private Suppression() {
    }

    /** Ocupación: una media o un máximo mayor que 0 y menor que k señala a pocas personas. El 0 se publica. */
    static boolean occupancy(Double mean, Double max, int k) {
        return small(mean, k) || small(max, k);
    }

    /** Ambiente: menos de k minutos con datos, contados en {@code reading_minute} ({@code reading_hour.n} cuenta muestras). */
    static boolean environment(long minutesWithData, int k) {
        return minutesWithData < k;
    }

    private static boolean small(Double value, int k) {
        return value != null && value > 0 && value < k;
    }
}
