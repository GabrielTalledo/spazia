package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Valida el subconjunto OData de la fachada SensorThings (SPEC-030 §2.1, R14): {@code $top}, {@code $skip}, {@code $count},
 * {@code $select} y {@code $expand} en todo conjunto; {@code $filter} y {@code $orderby} solo sobre {@code phenomenonTime} en
 * Observations. Todo lo demás responde 400, sin construir SQL a partir de la consulta.
 */
final class SensorThingsQuery {

    private static final Pattern SELECT = Pattern.compile("^@?[A-Za-z.]+(,@?[A-Za-z.]+)*$");
    private static final Pattern EXPAND = Pattern.compile("^[A-Za-z]+(,[A-Za-z]+)*$");
    private static final Pattern FILTER = Pattern.compile(
            "^phenomenonTime (ge|le) ([0-9T:.+Z-]{10,35})(?: and phenomenonTime (ge|le) ([0-9T:.+Z-]{10,35}))?$");
    private static final String ORDER_ASC = "phenomenonTime asc";
    private static final String ORDER_DESC = "phenomenonTime desc";

    private static final Set<String> ENTITY = Set.of("@iot.id", "@iot.selfLink");
    private static final Map<Kind, Set<String>> PROPERTIES = Map.of(
            Kind.THING, props("name", "description", "properties", "Locations", "Datastreams"),
            Kind.LOCATION, props("name", "description", "encodingType", "location"),
            Kind.DATASTREAM, props("name", "description", "observationType", "unitOfMeasurement", "phenomenonTime", "Thing", "Sensor",
                    "ObservedProperty", "Observations"),
            Kind.OBSERVED_PROPERTY, props("name", "definition", "description"),
            Kind.SENSOR, props("name", "description", "encodingType", "metadata"),
            Kind.OBSERVATION, props("phenomenonTime", "resultTime", "result", "parameters", "Datastream"));
    private static final Map<Kind, Set<String>> EXPANDABLE = Map.of(
            Kind.THING, Set.of("Locations", "Datastreams"),
            Kind.DATASTREAM, Set.of("Thing", "Sensor", "ObservedProperty"),
            Kind.OBSERVATION, Set.of("Datastream"));

    /** Parámetros de consulta que se conservan en {@code @iot.nextLink}. */
    static final List<String> CARRIED = List.of("$count", "$select", "$expand", "$orderby", "$filter");

    enum Kind { THING, LOCATION, DATASTREAM, OBSERVED_PROPERTY, SENSOR, OBSERVATION }

    /** Consulta OData ya validada. */
    record Options(int top, int skip, boolean count, Set<String> select, Set<String> expand, boolean descending, Instant ge,
                   Instant le) {
    }

    /** Fallo de la consulta: 400 o 404 con el campo que lo explica. */
    static final class Rejected extends RuntimeException {
        private final int status;
        private final transient List<FieldIssue> issues;

        Rejected(int status, List<FieldIssue> issues) {
            super(null, null, false, false);
            this.status = status;
            this.issues = issues;
        }

        int status() {
            return status;
        }

        List<FieldIssue> issues() {
            return issues;
        }
    }

    private SensorThingsQuery() {
    }

    static <T> T missing() {
        throw new Rejected(404, null);
    }

    /** Valida la consulta; {@code series} indica la colección de Observations, la única que admite filtro y orden. */
    static Options parse(HttpServletRequest req, Kind kind, boolean series) {
        List<FieldIssue> issues = new ArrayList<>();
        int top = integer(req, "$top", 100, 1, 100, issues);
        int skip = integer(req, "$skip", 0, 0, Integer.MAX_VALUE, issues);
        String rawCount = req.getParameter("$count");
        boolean count = "true".equals(rawCount);
        if (rawCount != null && !count && !"false".equals(rawCount)) {
            issues.add(new FieldIssue("$count", "Usa true o false."));
        }
        Set<String> select = names(req, "$select", SELECT, PROPERTIES.get(kind), issues);
        Set<String> expand = names(req, "$expand", EXPAND, EXPANDABLE.getOrDefault(kind, Set.of()), issues);
        String order = req.getParameter("$orderby");
        String filter = req.getParameter("$filter");
        Instant[] range = {null, null};
        if (kind != Kind.OBSERVATION || !series) {
            onlyObservations(order, filter, issues);
        } else {
            if (order != null && !order.equals(ORDER_ASC) && !order.equals(ORDER_DESC)) {
                issues.add(new FieldIssue("$orderby", "Solo se ordena por phenomenonTime asc o desc."));
            }
            if (filter != null) {
                range = phenomenonTime(filter, issues);
            }
        }
        if (!issues.isEmpty()) {
            throw new Rejected(400, issues);
        }
        return new Options(top, skip, count, select, expand, ORDER_DESC.equals(order), range[0], range[1]);
    }

    private static void onlyObservations(String order, String filter, List<FieldIssue> issues) {
        if (order != null) {
            issues.add(new FieldIssue("$orderby", "Solo se ordena en las observaciones."));
        }
        if (filter != null) {
            issues.add(new FieldIssue("$filter", "Solo se filtra en las observaciones."));
        }
    }

    /** {@code [ge, le]} del filtro por {@code phenomenonTime}; un operador repetido o un instante inválido agregan el aviso. */
    private static Instant[] phenomenonTime(String filter, List<FieldIssue> issues) {
        Instant[] range = {null, null};
        Matcher f = FILTER.matcher(filter);
        if (!f.matches() || (f.group(3) != null && f.group(1).equals(f.group(3)))) {
            issues.add(new FieldIssue("$filter", "Solo se filtra por phenomenonTime con ge o le y un instante ISO 8601."));
            return range;
        }
        for (int g = 1; g <= 3 && f.group(g) != null; g += 2) {
            Instant t = instant(f.group(g + 1));
            if (t == null) {
                issues.add(new FieldIssue("$filter", "El instante no es una fecha ISO 8601 válida."));
            } else {
                range["ge".equals(f.group(g)) ? 0 : 1] = t;
            }
        }
        return range;
    }

    private static Set<String> names(HttpServletRequest req, String param, Pattern pattern, Set<String> allowed,
                                     List<FieldIssue> issues) {
        String raw = req.getParameter(param);
        if (raw == null) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>(Arrays.asList(raw.split(",")));
        if (!pattern.matcher(raw).matches() || !allowed.containsAll(out)) {
            issues.add(new FieldIssue(param, "Indica propiedades o entidades que existen en este nivel."));
        }
        return out;
    }

    private static int integer(HttpServletRequest req, String param, int fallback, int min, int max, List<FieldIssue> issues) {
        String raw = req.getParameter(param);
        if (raw == null) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw);
            if (v >= min && v <= max) {
                return v;
            }
        } catch (NumberFormatException e) {
            // Cae al aviso de abajo.
        }
        issues.add(new FieldIssue(param, max == Integer.MAX_VALUE ? "Usa un entero mayor o igual a " + min + "."
                : "Usa un entero entre " + min + " y " + max + "."));
        return fallback;
    }

    private static Instant instant(String raw) {
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Set<String> props(String... names) {
        Set<String> s = new LinkedHashSet<>(ENTITY);
        s.addAll(Arrays.asList(names));
        return s;
    }
}
