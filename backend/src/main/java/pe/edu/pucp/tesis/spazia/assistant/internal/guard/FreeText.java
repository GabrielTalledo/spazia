package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Texto libre como dato no confiable: delimitado, truncado a 200 caracteres y sin correos, teléfonos ni documentos (X-23, R4). */
public final class FreeText {

    public static final int MAX_CHARS = 200;
    public static final String OPEN = "<dato_no_confiable>";
    public static final String CLOSE = "</dato_no_confiable>";
    public static final String QUESTION_OPEN = "<pregunta_usuario>";
    public static final String QUESTION_CLOSE = "</pregunta_usuario>";
    private static final Set<String> FREE_FIELDS =
            Set.of("title", "description", "reason", "name", "space_name", "display_name", "message", "notes");
    private static final Pattern EMAIL = Pattern.compile("[\\p{L}0-9._%+-]+@[\\p{L}0-9.-]+\\.[\\p{L}]{2,}");
    // Teléfonos y documentos: 8 o más dígitos, con separadores simples opcionales.
    private static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}0-9_-])\\+?(?:\\d[ .]?){7,14}\\d(?![0-9_-])");

    private FreeText() {
    }

    public static String mask(String text) {
        return NUMBER.matcher(EMAIL.matcher(text).replaceAll("[correo]")).replaceAll("[número]");
    }

    public static boolean containsPersonalData(String text) {
        return EMAIL.matcher(text).find() || NUMBER.matcher(text).find();
    }

    /** Pregunta de la persona entre etiquetas propias; sus ángulos se neutralizan para que no pueda cerrarlas ni abrir otras. */
    public static String question(String text) {
        return QUESTION_OPEN + mask(neutralize(text)) + QUESTION_CLOSE;
    }

    /** Sin ángulos: un texto de terceros no puede abrir ni cerrar las etiquetas del turno. */
    public static String neutralize(String text) {
        return text.replace('<', '‹').replace('>', '›').replace('＜', '‹').replace('＞', '›');
    }

    /**
     * Pregunta normalizada (sin tildes, puntuación, invisibles ni mayúsculas) para la clave de la caché de respuestas. Conserva los
     * signos de comparación y de signo, que cambian la consulta («UV > 8» no es «UV 8»).
     */
    public static String normalized(String text) {
        return TextNormalizer.plain(text).replaceAll("[^\\p{L}\\p{N}.,:%<>=≤≥+\\-−]+", " ").replaceAll("[.,:](?!\\d)", "").strip();
    }

    public static String wrap(String text) {
        String clean = text.replace(OPEN, "").replace(CLOSE, "");
        clean = mask(clean);
        return OPEN + (clean.length() > MAX_CHARS ? clean.substring(0, MAX_CHARS) : clean) + CLOSE;
    }

    /** Recorre el resultado de una herramienta y trata cada campo de texto libre. */
    /**
     * El nombre del espacio es dato de catálogo que fija la administración, no texto de terceros: se entrega sin marca para que
     * consultar las reservas propias no retire las herramientas de propuesta. Lo retenido por el filtro de instrucciones se conserva.
     */
    public static Object unmarkSpaceNames(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k),
                    "space_name".equals(k) && v instanceof String s && !ToolDataGuard.WITHHELD.equals(s)
                            ? s.replace(OPEN, "").replace(CLOSE, "")
                            : unmarkSpaceNames(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(FreeText::unmarkSpaceNames).toList();
        }
        return value;
    }

    public static Object sanitize(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k),
                    v instanceof String s && FREE_FIELDS.contains(String.valueOf(k)) ? wrap(s) : sanitize(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(FreeText::sanitize).toList();
        }
        return value;
    }
}
