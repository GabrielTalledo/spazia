package pe.edu.pucp.tesis.spazia.assistant.internal.verify;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cuarta barrera (INV-09, SPEC-019 R5): cada cifra de la respuesta debe estar en los resultados del turno; se admiten las horas y
 * fechas de la pregunta y la fecha y hora actuales de Lima. La frase con una cifra sin respaldo se omite y se cuenta.
 */
public final class FigureVerifier {

    public static final ZoneId LIMA = ZoneId.of("America/Lima");
    public static final String OMITTED = "(Omití un dato que no pude verificar.)";
    private static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}_])\\d+(?:[.,]\\d+)?");
    private static final Pattern TIMESTAMP = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:T\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?Z)?");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)\\]\\([^)]*\\)|(?:https?://|www\\.)\\S+|<[^>]+>");
    private static final Pattern LIST_MARK = Pattern.compile("(?m)^\\s*\\d{1,2}[.)]\\s");

    /** Texto verificado y número de cifras omitidas. */
    public record Result(String text, int omitted) {
    }

    private final Set<BigDecimal> allowed = new HashSet<>();

    public FigureVerifier(String question, Instant now) {
        admit(question);
        admitInstant(now);
    }

    /** Admite los valores de un resultado de herramienta (números, textos y marcas de tiempo en hora de Lima). */
    public void admitResult(Object value) {
        if (value instanceof Map<?, ?> map) {
            map.values().forEach(this::admitResult);
        } else if (value instanceof List<?> list) {
            admitNumber(BigDecimal.valueOf(list.size()));
            list.forEach(this::admitResult);
        } else if (value instanceof Number n) {
            BigDecimal d = new BigDecimal(n.toString()).abs();
            admitNumber(d);
            // Una proporción entre 0 y 1 puede expresarse como porcentaje.
            if (d.compareTo(BigDecimal.ONE) <= 0) {
                admitNumber(d.multiply(BigDecimal.valueOf(100)));
            }
        } else if (value instanceof String s) {
            Matcher m = TIMESTAMP.matcher(s);
            while (m.find()) {
                if (m.group().length() > 10) {
                    admitInstant(Instant.parse(m.group()));
                }
            }
            admit(TIMESTAMP.matcher(s).replaceAll(r -> r.group().length() > 10 ? " " : r.group()));
        }
    }

    /**
     * Admite las cifras de una respuesta anterior ya verificada (CAMBIO-008), con su valor exacto; se excluyen las que solo repetían
     * la pregunta de aquel turno, que nunca tuvieron respaldo en datos.
     */
    public void admitPrior(String answer, String question) {
        Set<BigDecimal> asked = new HashSet<>();
        Matcher q = NUMBER.matcher(question);
        while (q.find()) {
            asked.add(key(new BigDecimal(q.group().replace(',', '.'))));
        }
        Matcher m = NUMBER.matcher(answer);
        while (m.find()) {
            BigDecimal d = key(new BigDecimal(m.group().replace(',', '.')));
            if (!asked.contains(d)) {
                allowed.add(d);
            }
        }
    }

    private void admitInstant(Instant instant) {
        ZonedDateTime t = instant.atZone(LIMA);
        for (int v : new int[] {t.getYear(), t.getMonthValue(), t.getDayOfMonth(), t.getHour(), t.getMinute()}) {
            allowed.add(key(BigDecimal.valueOf(v)));
        }
        if (t.getHour() > 12) {
            allowed.add(key(BigDecimal.valueOf(t.getHour() - 12)));
        }
    }

    private void admit(String text) {
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            admitNumber(new BigDecimal(m.group().replace(',', '.')));
        }
    }

    /** El valor exacto y sus redondeos a 0, 1 y 2 decimales. */
    private void admitNumber(BigDecimal d) {
        allowed.add(key(d));
        for (int scale = 0; scale <= 2; scale++) {
            allowed.add(key(d.setScale(scale, RoundingMode.HALF_UP)));
        }
    }

    private static BigDecimal key(BigDecimal d) {
        return d.signum() == 0 ? BigDecimal.ZERO : d.stripTrailingZeros();
    }

    public Result verify(String answer) {
        String clean = LINK.matcher(answer).replaceAll(r -> Matcher.quoteReplacement(r.group(1) == null ? "" : r.group(1)));
        int omitted = 0;
        List<String> kept = new ArrayList<>();
        for (String sentence : clean.split("(?<=[.!?])(?=\\s)|(?=\\n)")) {
            Matcher m = NUMBER.matcher(LIST_MARK.matcher(sentence).replaceAll(" "));
            int bad = 0;
            while (m.find()) {
                if (!allowed.contains(key(new BigDecimal(m.group().replace(',', '.'))))) {
                    bad++;
                }
            }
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
}
