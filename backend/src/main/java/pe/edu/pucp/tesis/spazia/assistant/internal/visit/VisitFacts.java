package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;

/**
 * Datos públicos con los que se responde (CAMBIO-019) y la respuesta por reglas. Un dato nulo no existe para la respuesta: sin clima
 * activo o en un espacio cerrado no hay lluvia ni temperatura, y en un cerrado tampoco índice UV. Las horas llegan ya en hora local.
 */
record VisitFacts(Boolean openNow, Integer people, Integer capacity, String occupancyLevel, String closedUntil, String closureFrom,
                  boolean weather, Double temperature, String temperatureUnit, String rainAt, Integer rainProbability, Double uvIndex,
                  List<String> notices) {

    private static final Pattern WEATHER_WORDS = Pattern.compile(
            "lluvi|llov|clima|temperatura|viento|calor|fr[ií]o|nublad|despejad|soleado|pron[oó]stico", Pattern.CASE_INSENSITIVE);
    private static final Pattern UV_WORDS = Pattern.compile("\\bUV\\b|\\bIUV\\b|ultraviolet|\\bsol(?:ar)?\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    /** Falso si el texto habla del clima o del sol sin tener ese dato: en ese caso no se muestra. */
    boolean admits(String answer) {
        return (weather || !WEATHER_WORDS.matcher(answer).find()) && (weather || uvIndex != null || !UV_WORDS.matcher(answer).find());
    }

    /** Respuesta de una o dos frases sin modelo. */
    String ruleAnswer() {
        List<String> notes = new ArrayList<>();
        if (rainAt != null) {
            notes.add("lluvia probable a las " + rainAt);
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

    private String verdict() {
        if (closedUntil != null) {
            return "Ahora no conviene: el espacio está cerrado hasta las " + closedUntil + ".";
        }
        if (Boolean.FALSE.equals(openNow)) {
            return "Ahora no conviene: el espacio está fuera de su horario de atención.";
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
        put(m, "aforo", capacity);
        put(m, "nivel de ocupación", occupancyLevel == null ? null
                : switch (occupancyLevel) {
                    case "high" -> "alta";
                    case "medium" -> "media";
                    default -> "baja";
                });
        put(m, "cerrado hasta las", closedUntil);
        put(m, "cierre programado desde las", closureFrom);
        put(m, "temperatura", temperature == null ? null : Math.round(temperature) + " " + temperatureUnit);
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
