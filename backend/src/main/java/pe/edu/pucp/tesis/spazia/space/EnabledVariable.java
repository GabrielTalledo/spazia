package pe.edu.pucp.tesis.spazia.space;

/**
 * Variable habilitada en un espacio con su rango válido del catálogo (FE-82, R17): la ingesta descarta, por variable, los valores
 * fuera de {@code [validMin, validMax]} ({@code value_out_of_range}, SPEC-006 R47).
 */
public record EnabledVariable(short variableId, String code, double validMin, double validMax) {

    public boolean inRange(double value) {
        return value >= validMin && value <= validMax;
    }
}
