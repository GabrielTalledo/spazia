package pe.edu.pucp.tesis.spazia.recommendation.internal.texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plantilla de texto de una recomendación con variables entre llaves (FE-109, RF-11): valida que solo use variables conocidas antes de
 * guardar y las sustituye al responder, de modo que un texto nuevo se aplica sin desplegar. La versión la lleva la fila de
 * {@code recommendation_text}. Un valor ausente se muestra como «—», nunca como cero (INV-03).
 */
public final class TextTemplate {

    /** Variables admitidas: índice UV, temperatura en °C y humedad relativa en %. */
    public static final Set<String> VARIABLES = Set.of("iuv", "temperatura", "humedad");

    private static final Pattern VARIABLE = Pattern.compile("\\{([^{}]*)}");
    private static final String MISSING = "—";

    private TextTemplate() {
    }

    /** Variables del texto que no existen; vacío si el texto es válido. */
    public static List<String> unknownVariables(String text) {
        List<String> unknown = new ArrayList<>();
        Matcher m = VARIABLE.matcher(text);
        while (m.find()) {
            if (!VARIABLES.contains(m.group(1)) && !unknown.contains(m.group(1))) {
                unknown.add(m.group(1));
            }
        }
        return unknown;
    }

    /** Sustituye cada variable por su valor redondeado; una variable sin valor queda como «—». */
    public static String render(String text, Map<String, Double> values) {
        Matcher m = VARIABLE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = VARIABLES.contains(name) ? format(values.get(name)) : m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String format(Double v) {
        return v == null ? MISSING : String.format(Locale.ROOT, "%.0f", v);
    }
}
