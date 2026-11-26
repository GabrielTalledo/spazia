package pe.edu.pucp.tesis.spazia.telemetry;

/**
 * Índice de condición explicable (FE-40, RF-11, 02 §6): el máximo entre la severidad del IUV (escala OMS) y la del calor (índice de
 * calor NWS por la regresión de Rothfusz, CP-08), subido un escalón con ocupación alta, y qué componente decide. Es una función pura:
 * sin dato (nulo) un componente no cuenta, nunca se toma como cero (INV-03).
 */
public final class ComfortIndex {

    /** Escala común de cinco niveles del contrato ({@code SeverityLevel}). */
    public enum Level {
        LOW, MODERATE, HIGH, VERY_HIGH, EXTREME;

        public String code() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        Level raised() {
            return this == EXTREME ? this : values()[ordinal() + 1];
        }
    }

    /** Resultado: {@code level} nulo si faltan los dos componentes; {@code determinedBy} es {@code uv} o {@code heat}. */
    public record Result(Level level, String determinedBy, Level uvLevel, Level heatLevel, boolean occupancyStep) {
    }

    private ComfortIndex() {
    }

    /** IUV según la OMS: 0 a 2 bajo, 3 a 5 moderado, 6 a 7 alto, 8 a 10 muy alto, 11 o más extremo. */
    public static Level uvLevel(double uvIndex) {
        double v = Math.floor(uvIndex);
        return v < 3 ? Level.LOW : v < 6 ? Level.MODERATE : v < 8 ? Level.HIGH : v < 11 ? Level.VERY_HIGH : Level.EXTREME;
    }

    /** Índice de calor en °C a partir de temperatura (°C) y humedad relativa (%), con la regresión de Rothfusz del NWS. */
    public static double heatIndexCelsius(double celsius, double humidity) {
        double t = celsius * 9.0 / 5.0 + 32.0;
        double hi = 0.5 * (t + 61.0 + (t - 68.0) * 1.2 + humidity * 0.094);
        if ((hi + t) / 2.0 >= 80.0) {
            hi = -42.379 + 2.04901523 * t + 10.14333127 * humidity - 0.22475541 * t * humidity - 0.00683783 * t * t
                    - 0.05481717 * humidity * humidity + 0.00122874 * t * t * humidity + 0.00085282 * t * humidity * humidity
                    - 0.00000199 * t * t * humidity * humidity;
            if (humidity < 13 && t >= 80 && t <= 112) {
                hi -= ((13 - humidity) / 4.0) * Math.sqrt((17 - Math.abs(t - 95)) / 17.0);
            } else if (humidity > 85 && t >= 80 && t <= 87) {
                hi += ((humidity - 85) / 10.0) * ((87 - t) / 5.0);
            }
        }
        return (hi - 32.0) * 5.0 / 9.0;
    }

    /** Categorías NWS del índice de calor: precaución desde 80 °F, precaución extrema desde 90, peligro desde 103 y extremo desde 125. */
    public static Level heatLevel(double heatIndexCelsius) {
        double f = heatIndexCelsius * 9.0 / 5.0 + 32.0;
        return f < 80 ? Level.LOW : f < 90 ? Level.MODERATE : f < 103 ? Level.HIGH : f < 125 ? Level.VERY_HIGH : Level.EXTREME;
    }

    /**
     * Calcula el índice. Sin humedad, el calor se toma de la temperatura sola; {@code occupancyLevel} es el nivel de ocupación
     * ({@code high} sube un escalón). Ante un empate el IUV decide, porque su recomendación es la más accionable.
     */
    public static Result compute(Double uvIndex, Double temperature, Double humidity, String occupancyLevel) {
        Level uv = uvIndex == null ? null : uvLevel(uvIndex);
        Level heat = temperature == null ? null : heatLevel(humidity == null ? temperature : heatIndexCelsius(temperature, humidity));
        if (uv == null && heat == null) {
            return new Result(null, null, null, null, false);
        }
        boolean uvDecides = heat == null || (uv != null && uv.ordinal() >= heat.ordinal());
        Level base = uvDecides ? uv : heat;
        boolean step = "high".equals(occupancyLevel) && base != Level.EXTREME;
        return new Result(step ? base.raised() : base, uvDecides ? "uv" : "heat", uv, heat, step);
    }
}
