package pe.edu.pucp.tesis.spazia.assistant.internal.narration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Insights;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lee la salida estructurada del resumen de un reporte y filtra sus puntos sin modelo (FE-115): un punto sin cita válida, con una
 * cifra ausente de los hechos que cita, o que afirme causas o tendencias que el reporte no contiene, se omite y se cuenta. El filtro
 * léxico es deliberadamente estricto y no reconoce cifras escritas en palabras.
 */
final class InsightParser {

    /** Prosa (párrafos separados por línea en blanco) y puntos que pasaron el filtro. */
    record Parsed(String prose, Insights insights) {
    }

    private static final int MAX_POINT_CHARS = 400;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern FENCE = Pattern.compile("^```(?:json)?\\s*|\\s*```$");
    private static final Pattern UNSUPPORTED = Pattern.compile("(?iU)\\bporque\\b|\\bdebido\\b|\\ba causa\\b|\\bcausad|\\bcaus[óo]\\b"
            + "|\\bprovoc|\\bocasion|\\bgracias a\\b|\\bse debe a\\b|\\bproducto de\\b|\\btendencia|\\baument[óo](?![\\p{L}])"
            + "|\\bdisminuy|\\bincrementó|\\bcreció|\\bbajó(?![\\p{L}])|\\bsubió|\\bmejoró|\\bempeor"
            + "|(?:periodo|semana|mes|año) (?:anterior|pasad[oa])");
    private static final Pattern MARKUP = Pattern.compile("(?i)<|https?:|www\\.|\\]\\(");

    private InsightParser() {
    }

    /**
     * Texto sin forma de objeto: solo prosa, sin puntos. Objeto ilegible o sin resumen: vacío, para no mostrar nunca la salida en
     * crudo.
     */
    static Optional<Parsed> parse(String output, List<Fact> facts) {
        String body = FENCE.matcher(output.strip()).replaceAll("");
        if (!body.startsWith("{")) {
            return Optional.of(new Parsed(output, Insights.NONE));
        }
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (JacksonException e) {
            return Optional.empty();
        }
        List<String> paragraphs = new ArrayList<>();
        for (JsonNode p : root.path("summary")) {
            if (p.isString() && !p.asString().isBlank()) {
                paragraphs.add(p.asString().strip());
            }
        }
        if (paragraphs.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Fact> known = facts.stream().collect(Collectors.toMap(Fact::factId, Function.identity(), (a, b) -> a));
        int[] omitted = {0};
        List<Insights.Point> findings = points(root.path("findings"), 6, known, omitted);
        List<Insights.Point> conclusions = points(root.path("conclusions"), 4, known, omitted);
        List<Insights.Point> recommendations = points(root.path("recommendations"), 5, known, omitted);
        return Optional.of(new Parsed(String.join("\n\n", paragraphs),
                new Insights(findings, conclusions, recommendations, omitted[0])));
    }

    private static List<Insights.Point> points(JsonNode array, int max, Map<String, Fact> known, int[] omitted) {
        List<Insights.Point> out = new ArrayList<>();
        for (JsonNode node : array) {
            Optional<Insights.Point> point = point(node, known);
            if (point.isEmpty()) {
                omitted[0]++;
            } else if (out.size() < max) {
                out.add(point.get());
            }
        }
        return out;
    }

    private static Optional<Insights.Point> point(JsonNode node, Map<String, Fact> known) {
        String text = node.path("text").isString() ? node.path("text").asString().strip().replaceAll("\\s+", " ") : "";
        List<String> ids = new ArrayList<>();
        for (JsonNode id : node.path("facts")) {
            if (!id.isString() || !known.containsKey(id.asString())) {
                return Optional.empty();
            }
            ids.add(id.asString());
        }
        if (ids.isEmpty() || text.isEmpty() || text.length() > MAX_POINT_CHARS || MARKUP.matcher(text).find()
                || UNSUPPORTED.matcher(text).find()) {
            return Optional.empty();
        }
        List<Fact> cited = ids.stream().distinct().map(known::get).toList();
        boolean verified = FigureChecker.check(text, cited).stream().allMatch(f -> f.verified());
        return verified ? Optional.of(new Insights.Point(text, cited.stream().map(Fact::factId).toList())) : Optional.empty();
    }
}
