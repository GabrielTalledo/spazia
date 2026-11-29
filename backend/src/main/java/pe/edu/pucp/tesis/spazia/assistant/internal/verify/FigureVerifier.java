package pe.edu.pucp.tesis.spazia.assistant.internal.verify;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cuarta barrera (INV-09, SPEC-019 R5; PV-08): cada cifra de la respuesta debe ser trazable a los resultados de herramientas del turno
 * ({@link FigureSources}), a una respuesta anterior ya verificada, a la pregunta (parámetros que fijó la persona: horas, fechas,
 * umbrales) o a la fecha y hora actuales de Lima. La frase con una cifra sin respaldo se omite y se cuenta.
 */
public final class FigureVerifier {

    public static final ZoneId LIMA = ZoneId.of("America/Lima");
    public static final String OMITTED = "(Omití un dato que no pude verificar.)";
    /** Miles con punto o espacio («1.234», «1 234»): se prueba el número agrupado y, si no tiene respaldo, cada parte. */
    private static final Pattern GROUPED = Pattern.compile("(?<![\\p{L}_\\d.,])\\d{1,3}(?:[.\\u00a0\\u202f ]\\d{3})+(?:,\\d+)?(?![\\d.,])");
    private static final Pattern THOUSANDS = Pattern.compile("\\d{1,3}[.,]\\d{3}");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)\\]\\([^)]*\\)|(?:https?://|www\\.)\\S+|<[^>]+>");
    private static final Pattern LIST_MARK = Pattern.compile("(?m)^\\s*\\d{1,2}[.)]\\s");

    /** Texto verificado y número de cifras omitidas. */
    public record Result(String text, int omitted) {
    }

    private final FigureSources sources = new FigureSources();

    public FigureVerifier(String question, Instant now) {
        sources.admitText(question);
        sources.admitInstant(now.atZone(LIMA));
    }

    /** Admite un resultado de herramienta completo, incluidos los campos anidados y sus formas derivadas. */
    public void admitResult(Object value) {
        sources.admitValue(null, value);
    }

    /**
     * Admite las cifras de una respuesta anterior ya verificada (CAMBIO-008) y sus redondeos; se excluyen las que solo repetían la
     * pregunta de aquel turno, que nunca tuvieron respaldo en datos.
     */
    public void admitPrior(String answer, String question) {
        Set<BigDecimal> asked = new HashSet<>();
        Matcher q = FigureSources.NUMBER.matcher(question);
        while (q.find()) {
            asked.add(FigureSources.key(FigureSources.parse(q.group())));
        }
        Matcher m = FigureSources.NUMBER.matcher(answer);
        while (m.find()) {
            BigDecimal d = FigureSources.parse(m.group());
            if (!asked.contains(FigureSources.key(d))) {
                sources.admitNumber(d);
            }
        }
    }

    public Result verify(String answer) {
        String clean = LINK.matcher(answer).replaceAll(r -> Matcher.quoteReplacement(r.group(1) == null ? "" : r.group(1)));
        int omitted = 0;
        List<String> kept = new ArrayList<>();
        for (String sentence : clean.split("(?<=[.!?;])(?=\\s)|(?=\\n)")) {
            int bad = unbacked(sentence);
            omitted += bad;
            if (bad == 0) {
                kept.add(sentence);
            }
        }
        String text = String.join("", kept).strip();
        if (omitted > 0) {
            text = text.isEmpty() ? OMITTED : text + " " + OMITTED;
        }
        return new Result(text, omitted);
    }

    private int unbacked(String sentence) {
        String text = LIST_MARK.matcher(sentence).replaceAll(" ");
        text = GROUPED.matcher(text).replaceAll(g -> Matcher.quoteReplacement(grouped(g.group()) ? " " : g.group()));
        Matcher m = FigureSources.NUMBER.matcher(text);
        int bad = 0;
        while (m.find()) {
            String token = m.group();
            // «1,234» o «1.234» puede ser decimal o de miles: basta que una lectura tenga respaldo.
            boolean ok = sources.contains(FigureSources.parse(token))
                    || THOUSANDS.matcher(token).matches() && sources.contains(new BigDecimal(token.replaceAll("[.,]", "")));
            if (!ok) {
                bad++;
            }
        }
        return bad;
    }

    private boolean grouped(String token) {
        return sources.contains(FigureSources.parse(token.replaceAll("[.\\u00a0\\u202f ]", "")));
    }
}
