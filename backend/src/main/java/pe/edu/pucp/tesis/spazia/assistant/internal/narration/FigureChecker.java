package pe.edu.pucp.tesis.spazia.assistant.internal.narration;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Narration;

/**
 * Verificador de cifras de una narración (FE-115, DLT-019): a diferencia del asistente, que omite la frase, aquí cada cifra se
 * marca con su hecho de origen o como no verificada; el texto no se altera y el reporte con una cifra sin verificar no se publica.
 * Una cifra coincide si, redondeada a los decimales con que se escribió, es igual a un hecho numérico redondeado igual (una
 * proporción de 0 a 1 admite escribirse como porcentaje); los números escritos en el texto o la etiqueta de un hecho (fechas,
 * periodos) también son válidos. Un número pegado a letras, como en «PM2.5», es parte de un nombre y no una cifra.
 */
final class FigureChecker {

    private static final int MAX_FIGURE_CHARS = 40;
    /** El signo cuenta solo si no es el guion de un rango o de una fecha («10-20», «2026-11-01»). */
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\p{L}\\d.,])(?:(?<![\\p{L}\\d]-)[-\\u2212])?\\d+(?:[.,]\\d+)*(?:[ \\u00a0\\u202f]?%)?");
    private static final Pattern PLAIN = Pattern.compile("(?<![\\p{L}\\d])\\d+");

    private FigureChecker() {
    }

    /** Cifras del párrafo en orden de aparición, con posición, valor y hecho de origen. */
    static List<Narration.Figure> check(String paragraph, List<Fact> facts) {
        List<Narration.Figure> out = new ArrayList<>();
        Matcher m = NUMBER.matcher(paragraph);
        while (m.find()) {
            String token = m.group();
            boolean percent = token.endsWith("%");
            boolean negative = token.charAt(0) == '-' || token.charAt(0) == '−';
            String digits = token.substring(negative ? 1 : 0, percent ? token.length() - 1 : token.length()).strip()
                    .replace(" ", "").replace(" ", "");
            List<BigDecimal> candidates = candidates(digits).stream().map(c -> negative ? c.negate() : c).toList();
            String factId = null;
            BigDecimal value = candidates.get(0);
            for (BigDecimal c : candidates) {
                factId = match(c, percent, facts);
                if (factId != null) {
                    value = c;
                    break;
                }
            }
            int end = Math.min(m.end(), m.start() + MAX_FIGURE_CHARS);
            out.add(new Narration.Figure(paragraph.substring(m.start(), end), m.start(), end, value, factId, factId != null));
        }
        return out;
    }

    private static String match(BigDecimal c, boolean percent, List<Fact> facts) {
        for (Fact f : facts) {
            if (f.value() == null) {
                continue;
            }
            boolean ratio = percent && !"%".equals(f.unit()) && f.value().abs().compareTo(BigDecimal.ONE) <= 0;
            BigDecimal value = ratio ? f.value().movePointRight(2) : f.value();
            if (value.setScale(c.scale(), RoundingMode.HALF_UP).compareTo(c) == 0) {
                return f.factId();
            }
        }
        for (Fact f : facts) {
            for (String s : new String[] {f.text(), f.label()}) {
                if (s != null) {
                    Matcher m = PLAIN.matcher(s);
                    while (m.find()) {
                        if (new BigDecimal(m.group()).compareTo(c) == 0) {
                            return f.factId();
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Interpretaciones posibles del número: coma o punto decimal, o separador de miles. */
    static List<BigDecimal> candidates(String token) {
        int dot = token.lastIndexOf('.');
        int comma = token.lastIndexOf(',');
        List<BigDecimal> out = new ArrayList<>();
        if (dot < 0 && comma < 0) {
            out.add(new BigDecimal(token));
        } else if (dot >= 0 && comma >= 0) {
            char decimal = dot > comma ? '.' : ',';
            char group = decimal == '.' ? ',' : '.';
            out.add(parse(token.replace(String.valueOf(group), ""), decimal));
        } else {
            char sep = dot >= 0 ? '.' : ',';
            int count = (int) token.chars().filter(ch -> ch == sep).count();
            int last = token.lastIndexOf(sep);
            if (count == 1) {
                out.add(parse(token, sep));
            }
            if (count > 1 || token.length() - last - 1 == 3) {
                out.add(new BigDecimal(token.replace(String.valueOf(sep), "")));
            }
        }
        return out;
    }

    private static BigDecimal parse(String s, char decimal) {
        return new BigDecimal(decimal == ',' ? s.replace(',', '.') : s);
    }
}
