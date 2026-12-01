package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex.Level;

/**
 * Datos públicos con los que se responde (CAMBIO-019, CAMBIO-020) y la respuesta por reglas. Un dato nulo no existe para la respuesta:
 * la lluvia exige pronóstico activo en un espacio no cerrado; la temperatura es la medida en el espacio (también en uno cerrado) o, si
 * falta, la del pronóstico; en un cerrado no hay índice UV. {@code heat} es la categoría del índice de calor y {@code humid} indica que
 * la humedad medida la sube. Las horas llegan ya en hora local.
 */
record VisitFacts(Boolean openNow, Integer people, Integer capacity, String occupancyLevel, String closedUntil, String closureFrom,
                  boolean weather, Double temperature, String temperatureUnit, Level heat, boolean humid, String rainAt,
                  Integer rainProbability, Double uvIndex, List<String> notices) {

    private static final Pattern WEATHER_WORDS = words("lluvi|llov|clima|viento|nublad|despejad|soleado|pron[oó]stico");
    private static final Pattern TEMPERATURE_WORDS = words("temperatura|calor|c[aá]lid|fr[ií]o|templad|fresco");
    private static final Pattern HUMIDITY_WORDS = words("humedad|h[uú]med");
    private static final Pattern UV_WORDS = words("\\bUV\\b|\\bIUV\\b|ultraviolet|\\bsol(?:ar)?\\b");
    private static final Pattern OCCUPANCY_WORDS = words(
            "aforo|ocupaci|persona|concurrid|\\bgente\\b|\\bllen[oa]\\b|\\bvac[ií][oa]\\b");
    /** El aforo es la capacidad máxima: «aforo actual» la presentaría como las personas presentes. */
    private static final Pattern CURRENT_CAPACITY = words("aforo\\s+actual");

    private static Pattern words(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    }

    /** Falso si el texto habla de un dato que no se tiene o confunde el aforo con la ocupación: en ese caso no se muestra. */
    boolean admits(String answer) {
        return backed(answer, WEATHER_WORDS, weather) && backed(answer, TEMPERATURE_WORDS, temperature != null)
                && backed(answer, HUMIDITY_WORDS, humid) && backed(answer, UV_WORDS, weather || uvIndex != null)
                && backed(answer, OCCUPANCY_WORDS, people != null) && !CURRENT_CAPACITY.matcher(answer).find();
    }

    private static boolean backed(String answer, Pattern words, boolean present) {
        return present || !words.matcher(answer).find();
    }

    /** Respuesta de una o dos frases sin modelo. */
    String ruleAnswer() {
        List<String> notes = new ArrayList<>();
        if (rainAt != null) {
            notes.add("lluvia probable a las " + rainAt);
        }
        if (temperature != null && !heatDecides()) {
            notes.add(thermalNote());
        }
        if (uvIndex != null && uvIndex >= 3) {
            notes.add("índice UV " + Math.round(uvIndex) + ", usa protección solar");
        }
        if (closureFrom != null) {
            notes.add("hay un cierre programado desde las " + closureFrom);
        }
        if (!notices.isEmpty()) {
            notes.add("hay un aviso vigente: «" + notices.get(0) + "»");
        }
        return verdict() + (notes.isEmpty() ? "" : " Ten en cuenta: " + String.join("; ", notes) + ".");
    }

    private String thermalNote() {
        if (heat == null || heat.ordinal() < Level.MODERATE.ordinal()) {
            return "temperatura de " + degrees();
        }
        return "hace calor (" + feltDegrees() + "), hidrátate" + (heat.ordinal() >= Level.HIGH.ordinal() ? " y haz pausas" : "");
    }

    private String degrees() {
        return Math.round(temperature) + " " + temperatureUnit;
    }

    private String feltDegrees() {
        return degrees() + (humid ? ", acentuado por la humedad" : "");
    }

    /** El calor decide la respuesta en la categoría de peligro del índice de calor (NWS) y con el espacio abierto a esta hora. */
    private boolean heatDecides() {
        return heat != null && heat.ordinal() >= Level.VERY_HIGH.ordinal() && closedUntil == null && !Boolean.FALSE.equals(openNow);
    }

    private String verdict() {
        if (closedUntil != null) {
            return "Ahora no conviene: el espacio está cerrado hasta las " + closedUntil + ".";
        }
        if (Boolean.FALSE.equals(openNow)) {
            return "Ahora no conviene: el espacio está fuera de su horario de atención.";
        }
        if (heatDecides()) {
            return "Quizá convenga esperar: hay un calor peligroso (" + feltDegrees() + ").";
        }
        if (people == null) {
            return "No hay un dato reciente de ocupación, así que confírmalo antes de ir.";
        }
        String count = capacity != null && capacity > 0 ? people + " de " + capacity + " personas" : people + " personas";
        return switch (occupancyLevel == null ? "" : occupancyLevel) {
            case "high" -> "Quizá convenga esperar: la ocupación es alta (" + count + ").";
            case "medium" -> "Puedes ir: la ocupación es media (" + count + ").";
            case "low" -> "Sí, es un buen momento: la ocupación es baja (" + count + ").";
            default -> "Ahora hay " + count + " en el espacio.";
        };
    }

    /** Hechos que recibe el modelo, solo los presentes. */
    Map<String, Object> forModel() {
        Map<String, Object> m = new LinkedHashMap<>();
        put(m, "abierto en este momento", openNow == null ? null : openNow ? "sí" : "no");
        put(m, "personas ahora", people);
        put(m, "aforo máximo permitido", people == null ? null : capacity);
        put(m, "nivel de ocupación", occupancyLevel == null ? null
                : switch (occupancyLevel) {
                    case "high" -> "alta";
                    case "medium" -> "media";
                    default -> "baja";
                });
        put(m, "cerrado hasta las", closedUntil);
        put(m, "cierre programado desde las", closureFrom);
        put(m, "temperatura", temperature == null ? null : degrees());
        put(m, "nivel de calor", heat == null ? null
                : switch (heat) {
                    case LOW -> "bajo";
                    case MODERATE -> "moderado";
                    case HIGH -> "alto";
                    case VERY_HIGH -> "muy alto";
                    case EXTREME -> "extremo";
                });
        put(m, "la humedad acentúa el calor", humid ? "sí" : null);
        put(m, "lluvia probable a las", rainAt);
        put(m, "probabilidad de lluvia (%)", rainProbability);
        put(m, "índice UV", uvIndex == null ? null : Math.round(uvIndex));
        put(m, "avisos vigentes", notices.isEmpty() ? null : notices.stream().map(FreeText::wrap).toList());
        return m;
    }

    private static void put(Map<String, Object> m, String key, Object value) {
        if (value != null) {
            m.put(key, value);
        }
    }
}
