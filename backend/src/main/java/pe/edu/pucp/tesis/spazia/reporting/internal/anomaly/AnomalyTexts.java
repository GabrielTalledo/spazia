package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.Locale;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies.Rule;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;

/** Rótulo y explicación en español de una anomalía, armados por el servidor desde lo guardado (SPEC-028 §2.1, CONSTITUCIÓN 10). */
final class AnomalyTexts {

    private static final Locale ES = Locale.forLanguageTag("es-PE");
    private static final int MAX_LENGTH = 280;

    private AnomalyTexts() {
    }

    static String label(Rule rule) {
        return switch (rule) {
            case IMPOSSIBLE_VALUE -> "Valor imposible";
            case ABRUPT_JUMP -> "Salto brusco";
            case HOUR_OF_WEEK_DEVIATION -> "Lejos de la mediana de esa hora";
        };
    }

    static String explain(AnomalyEngine.Episode e, EnabledVariable variable, String unit, ZoneId zone) {
        String suffix = unit == null || unit.isBlank() ? "" : " " + unit;
        String reference = number(e.reference()) + suffix;
        String text = switch (e.rule()) {
            case IMPOSSIBLE_VALUE -> variable == null ? "Fuera del rango que la variable puede medir (límite " + reference + ")."
                    : "Fuera del rango que la variable puede medir (" + number(variable.validMin()) + " a "
                    + number(variable.validMax()) + suffix + ").";
            case ABRUPT_JUMP -> "Cambió " + number(Math.abs(e.observed() - e.reference())) + suffix + " en un minuto desde " + reference
                    + "; la regla admite hasta " + number(e.threshold()) + suffix + ".";
            case HOUR_OF_WEEK_DEVIATION -> {
                ZonedDateTime local = e.start().atZone(zone);
                yield "La mediana habitual de los " + plural(local.getDayOfWeek().getDisplayName(TextStyle.FULL, ES)) + " a las "
                        + local.getHour() + " h es " + reference
                        + (e.baselineDays() == null ? "." : " (" + e.baselineDays() + " días previos).");
            }
        };
        String full = e.minutes() > 1 ? text + " Duró " + e.minutes() + " minutos." : text;
        return full.length() > MAX_LENGTH ? full.substring(0, MAX_LENGTH) : full;
    }

    /** En español solo sábado y domingo cambian en plural. */
    private static String plural(String day) {
        return day.endsWith("s") ? day : day + "s";
    }

    private static String number(double d) {
        return BigDecimal.valueOf(d).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
