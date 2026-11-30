package pe.edu.pucp.tesis.spazia.assistant.internal.verify;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Conjunto de cifras con respaldo de un turno (INV-09, SPEC-019 R5; PV-08): recorre los resultados de herramientas completos (mapas y
 * listas anidados, números, textos y marcas de tiempo) y admite además las formas derivadas que una respuesta legítima usa: redondeos,
 * proporciones como porcentaje, diferencias y participaciones entre cifras hermanas, horas de 12 h, fin de una franja horaria,
 * percentiles nombrados, duraciones en horas y días de un rango. Nada fuera de estas reglas entra: una cifra inventada sigue fuera.
 */
final class FigureSources {

    static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}_])\\d+(?:[.,]\\d+)?");
    /** Fecha, o fecha y hora con zona ({@code Z} u {@code ±hh:mm}) o sin ella (hora local). */
    private static final Pattern TIMESTAMP = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}(?:T\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?(?:Z|[+-]\\d{2}:\\d{2})?)?");
    private static final Pattern PERCENTILE = Pattern.compile("p(\\d{1,2})");
    private static final Pattern PROPORTION = Pattern.compile(".*(?:ratio|rel|rate|share|fraction).*");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Con más hermanas, las diferencias cubrirían casi todo número pequeño y debilitarían INV-09. */
    private static final int MAX_SIBLINGS = 12;
    private static final RoundingMode[] MODES = {RoundingMode.HALF_UP, RoundingMode.HALF_EVEN, RoundingMode.DOWN};

    private final Set<BigDecimal> allowed = new HashSet<>();

    boolean contains(BigDecimal d) {
        return allowed.contains(key(d));
    }

    /** Las cifras escritas en un texto, tal como están. */
    void admitText(String text) {
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            admitNumber(parse(m.group()));
        }
    }

    void admitInstant(ZonedDateTime t) {
        for (int v : new int[] {t.getYear(), t.getMonthValue(), t.getDayOfMonth(), t.getMinute()}) {
            admitExact(BigDecimal.valueOf(v));
        }
        admitHour(t.getHour(), false);
    }

    /** La hora en 24 h y en 12 h; con {@code slot}, también el fin de la franja que empieza a esa hora. */
    private void admitHour(int hour, boolean slot) {
        admitExact(BigDecimal.valueOf(hour));
        admitExact(BigDecimal.valueOf(hour % 12 == 0 ? 12 : hour % 12));
        if (slot) {
            int end = (hour + 1) % 24;
            admitExact(BigDecimal.valueOf(end == 0 ? 24 : end));
            admitExact(BigDecimal.valueOf(end % 12 == 0 ? 12 : end % 12));
        }
    }

    /**
     * Tolerancia de redondeo: se admite el valor exacto y sus redondeos al más cercano (mitad hacia arriba o al par) o truncados a 0, 1
     * y 2 decimales; los ceros finales no cuentan (28,40 = 28,4) y el signo no se compara.
     */
    void admitNumber(BigDecimal value) {
        BigDecimal d = value.abs();
        admitExact(d);
        for (int scale = 0; scale <= 2; scale++) {
            for (RoundingMode mode : MODES) {
                admitExact(d.setScale(scale, mode));
            }
        }
    }

    private void admitExact(BigDecimal d) {
        allowed.add(key(d));
    }

    /** Un resultado de herramienta completo, con la clave que lo nombra para las formas derivadas. */
    void admitValue(String name, Object value) {
        if (value instanceof Map<?, ?> map) {
            admitMap(map);
        } else if (value instanceof List<?> list) {
            admitExact(BigDecimal.valueOf(list.size()));
            list.forEach(item -> admitValue(name, item));
        } else if (value instanceof Number n) {
            admitNamedNumber(name, new BigDecimal(n.toString()));
        } else if (value instanceof String s) {
            admitString(s);
        }
    }

    private void admitMap(Map<?, ?> map) {
        map.forEach((k, v) -> admitValue(String.valueOf(k), v));
        // «El percentil 90 fue…»: el rango del percentil viene del nombre del campo (p90).
        for (Object k : map.keySet()) {
            Matcher p = PERCENTILE.matcher(String.valueOf(k));
            if (p.matches()) {
                admitExact(new BigDecimal(p.group(1)));
            }
        }
        admitSpan(map.get("from"), map.get("to"));
        admitSpan(map.get("start"), map.get("end"));
        admitDerived(siblings(map));
    }

    private void admitNamedNumber(String name, BigDecimal d) {
        admitNumber(d);
        String key = name == null ? "" : name;
        if (d.abs().compareTo(BigDecimal.ONE) <= 0 || PROPORTION.matcher(key).matches()) {
            // Una proporción puede expresarse como porcentaje.
            admitNumber(d.multiply(HUNDRED));
        }
        if ((key.equals("hour") || key.endsWith("_hour")) && d.scale() <= 0 && d.signum() >= 0 && d.intValue() < 24) {
            admitHour(d.intValue(), true);
        }
        if (key.equals("minutes") || key.endsWith("_minutes")) {
            admitDuration(d.abs().longValue());
        }
    }

    /** Minutos como horas decimales o como «h y min». */
    private void admitDuration(long minutes) {
        admitNumber(BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), MathContext.DECIMAL64));
        admitExact(BigDecimal.valueOf(minutes / 60));
        admitExact(BigDecimal.valueOf(minutes % 60));
    }

    private void admitString(String s) {
        Matcher m = TIMESTAMP.matcher(s);
        StringBuilder rest = new StringBuilder();
        while (m.find()) {
            Temporal t = temporal(m.group());
            if (t instanceof OffsetDateTime o) {
                admitInstant(o.atZoneSameInstant(FigureVerifier.LIMA));
            } else if (t instanceof LocalDateTime l) {
                admitInstant(l.atZone(FigureVerifier.LIMA));
            } else if (t instanceof LocalDate d) {
                admitDate(d);
            }
            m.appendReplacement(rest, t == null ? Matcher.quoteReplacement(m.group()) : " ");
        }
        m.appendTail(rest);
        admitText(rest.toString());
    }

    /** Días y horas entre los extremos de un rango o de un intervalo. */
    private void admitSpan(Object from, Object to) {
        if (from instanceof String a && to instanceof String b) {
            Temporal x = temporal(a);
            Temporal y = temporal(b);
            if (x instanceof LocalDate dx && y instanceof LocalDate dy) {
                long days = Duration.between(dx.atStartOfDay(), dy.atStartOfDay()).toDays();
                admitExact(BigDecimal.valueOf(days));
                admitExact(BigDecimal.valueOf(days + 1));
            } else if (x instanceof OffsetDateTime ox && y instanceof OffsetDateTime oy) {
                Duration span = Duration.between(ox, oy);
                admitExact(BigDecimal.valueOf(span.toDays()));
                admitDuration(span.toMinutes());
                admitLastIncludedDay(ox, oy);
            }
        }
    }

    /** Las herramientas excluyen el fin (00:00 de Lima del día siguiente): el último día incluido también tiene respaldo. */
    private void admitLastIncludedDay(OffsetDateTime from, OffsetDateTime to) {
        ZonedDateTime end = to.atZoneSameInstant(FigureVerifier.LIMA);
        if (to.isAfter(from) && end.toLocalTime().equals(LocalTime.MIDNIGHT)) {
            admitDate(end.minusNanos(1).toLocalDate());
        }
    }

    private void admitDate(LocalDate d) {
        for (int part : new int[] {d.getYear(), d.getMonthValue(), d.getDayOfMonth()}) {
            admitExact(BigDecimal.valueOf(part));
        }
    }

    private static Temporal temporal(String s) {
        try {
            if (s.length() == 10) {
                return LocalDate.parse(s);
            }
            return s.endsWith("Z") || s.matches(".*[+-]\\d{2}:\\d{2}$") ? OffsetDateTime.parse(s) : LocalDateTime.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Números directos del mapa y de sus mapas hijos (p. ej., la media de dos periodos comparados). */
    private static List<BigDecimal> siblings(Map<?, ?> map) {
        List<BigDecimal> out = new ArrayList<>();
        for (Object v : map.values()) {
            if (v instanceof Number n) {
                out.add(new BigDecimal(n.toString()));
            } else if (v instanceof Map<?, ?> child) {
                child.values().stream().filter(Number.class::isInstance).forEach(c -> out.add(new BigDecimal(c.toString())));
            }
        }
        return out;
    }

    /** Diferencia y participación porcentual entre cada par de cifras hermanas. */
    private void admitDerived(List<BigDecimal> values) {
        if (values.size() < 2 || values.size() > MAX_SIBLINGS) {
            return;
        }
        for (int i = 0; i < values.size(); i++) {
            for (int j = i + 1; j < values.size(); j++) {
                BigDecimal a = values.get(i).abs();
                BigDecimal b = values.get(j).abs();
                admitNumber(values.get(i).subtract(values.get(j)));
                BigDecimal big = a.max(b);
                if (big.signum() > 0) {
                    admitNumber(a.min(b).multiply(HUNDRED).divide(big, MathContext.DECIMAL64));
                }
            }
        }
    }

    /** Coma o punto decimal. */
    static BigDecimal parse(String token) {
        return new BigDecimal(token.replace(',', '.'));
    }

    static BigDecimal key(BigDecimal d) {
        return d.signum() == 0 ? BigDecimal.ZERO : d.stripTrailingZeros();
    }
}
