package pe.edu.pucp.tesis.spazia.booking;

/**
 * Condición esperada de una franja (FE-01, NE-04): nivel de severidad del perfil histórico por hora o {@code null} con menos de cuatro
 * semanas de datos; {@code basis} es {@code hourly_profile} o {@code insufficient_data}.
 */
public record ExpectedCondition(String level, String basis, Integer weeksOfData) {

    public static ExpectedCondition insufficient() {
        return new ExpectedCondition(null, "insufficient_data", null);
    }
}
