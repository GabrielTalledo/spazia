package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.util.UUID;

/**
 * Regla de alerta (FE-43, RF-12): umbral con histéresis por operador y, si {@code occupancyRatio} no es nulo, la condición combinada de
 * F-02 (ocupación ≥ proporción de la capacidad, DLT-007). {@code entered} decide si el valor está en condición y {@code cleared} si ya
 * salió con histéresis; entre ambos queda una banda donde la alerta no abre ni cierra (INV-11, CP-05). {@code localAlarm} es
 * {@code none}, {@code display} o {@code display_sound}: la alarma local del nodo al abrirse la alerta (FE-100).
 * {@code responseSteps} (uno por línea) y {@code consequence} son el procedimiento de respuesta opcional (CAMBIO-019, ISA-18.2).
 */
record AlertRule(UUID alertRuleId, UUID spaceId, String source, String variableCode, String operator, Double thresholdLow,
                 Double thresholdHigh, int holdSeconds, double hysteresis, String severity, int escalationMinutes, boolean enabled,
                 Double occupancyRatio, String localAlarm, String responseSteps, String consequence) {

    /** Regla sin procedimiento de respuesta, como las que copia una plantilla. */
    AlertRule(UUID alertRuleId, UUID spaceId, String source, String variableCode, String operator, Double thresholdLow,
              Double thresholdHigh, int holdSeconds, double hysteresis, String severity, int escalationMinutes, boolean enabled,
              Double occupancyRatio, String localAlarm) {
        this(alertRuleId, spaceId, source, variableCode, operator, thresholdLow, thresholdHigh, holdSeconds, hysteresis, severity,
                escalationMinutes, enabled, occupancyRatio, localAlarm, null, null);
    }

    boolean isVariable() {
        return "variable".equals(source);
    }

    boolean entered(double value) {
        return switch (operator) {
            case "above" -> value >= thresholdHigh;
            case "below" -> value <= thresholdLow;
            default -> value < thresholdLow || value > thresholdHigh;
        };
    }

    boolean cleared(double value) {
        return switch (operator) {
            case "above" -> value < thresholdHigh - hysteresis;
            case "below" -> value > thresholdLow + hysteresis;
            default -> value >= thresholdLow + hysteresis && value <= thresholdHigh - hysteresis;
        };
    }

    /** Si el cruce informado por el nodo (dirección y valor) corresponde a esta regla. */
    boolean matchesCrossing(String variable, String direction, double value) {
        boolean direct = "above".equals(operator) && "above".equals(direction) || "below".equals(operator) && "below".equals(direction)
                || "outside".equals(operator);
        return isVariable() && variable.equals(variableCode) && direct && entered(value);
    }

    /** Permanencia de salida: la de la regla y nunca menos de un minuto, para que un solo dato no cierre el episodio. */
    int exitHoldSeconds() {
        return Math.max(holdSeconds, 60);
    }
}
