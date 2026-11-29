package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicClient;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicReadModel;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicSeries;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Fachada OGC SensorThings 1.1 de solo lectura (SPEC-030 §2.1, R13 a R16; FE-89; ADR-0026) sobre los mismos servicios de la API
 * pública: Thing y Location = espacio activo con datos públicos del ámbito de la clave; ObservedProperty y Sensor = variable del
 * catálogo; Datastream = (espacio, variable); Observation = agregado horario con los mismos valores que {@code /series?step=hour}
 * (R15). La clave, la cuota, el alcance y los parámetros no declarados los resuelve antes el filtro de la clave; el interruptor y el
 * 405, {@link SensorThingsGate}. Un id fuera del ámbito o inexistente responde 404 igual que uno ajeno.
 */
@RestController
class SensorThingsController {

    static final String BASE = "/sensorthings/v1.1";
    private static final String MEASUREMENT = "http://www.opengis.net/def/observationType/OGC-OM/2.0/OM_Measurement";
    private static final String OCCUPANCY = "occupancy";
    private static final String BAD_TITLE = "Esta consulta no está disponible en la fachada";
    private static final int MAX_HOURS = 2000;
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);

    private static final Pattern PATH = Pattern.compile("^/([A-Za-z]+)(?:\\('([A-Za-z0-9_~-]{1,120})'\\))?(?:/([A-Za-z]+))?$");
    private static final Pattern SELECT = Pattern.compile("^@?[A-Za-z.]+(,@?[A-Za-z.]+)*$");
    private static final Pattern EXPAND = Pattern.compile("^[A-Za-z]+(,[A-Za-z]+)*$");
    private static final Pattern FILTER = Pattern.compile(
            "^phenomenonTime (ge|le) ([0-9T:.+Z-]{10,35})(?: and phenomenonTime (ge|le) ([0-9T:.+Z-]{10,35}))?$");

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

    /** Descripción en español claro de cada variable conocida del catálogo; otra variable usa su código. */
    private static final Map<String, String> LABELS = Map.of(
            "temperature", "Temperatura del aire",
            "relative_humidity", "Humedad relativa del aire",
            "uv_index", "Índice ultravioleta",
            OCCUPANCY, "Personas presentes en el espacio");
    /** Unidad del catálogo → nombre y definición UCUM. */
    private static final Map<String, String[]> UNITS = Map.of(
            "°C", new String[] {"Grado Celsius", "http://unitsofmeasure.org/ucum#Cel"},
            "%", new String[] {"Porcentaje", "http://unitsofmeasure.org/ucum#%25"},
            "UV", new String[] {"Índice UV", "http://unitsofmeasure.org/ucum#%7BUV%7D"},
            "people", new String[] {"Personas", "http://unitsofmeasure.org/ucum#%7Bpersons%7D"});

    enum Kind { THING, LOCATION, DATASTREAM, OBSERVED_PROPERTY, SENSOR, OBSERVATION }

    /** Consulta OData ya validada. */
    record Options(int top, int skip, boolean count, Set<String> select, Set<String> expand, boolean descending, Instant ge,
                   Instant le) {
    }

    /** Fallo de la consulta: 400 o 404 con el campo que lo explica. */
    private static final class Rejected extends RuntimeException {
        private final int status;
        private final transient List<FieldIssue> issues;

        Rejected(int status, List<FieldIssue> issues) {
            super(null, null, false, false);
            this.status = status;
            this.issues = issues;
        }
    }

    private final PublicReadModel reads;
    private final PublicSpaceQuery spaceQuery;
    private final SpaceDirectory spaces;
    private final ProblemFactory problems;
    private final Clock clock;

    SensorThingsController(PublicReadModel reads, PublicSpaceQuery spaceQuery, SpaceDirectory spaces, ProblemFactory problems,
                           Clock clock) {
        this.reads = reads;
        this.spaceQuery = spaceQuery;
        this.spaces = spaces;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping(BASE + "/**")
    ResponseEntity<?> get(HttpServletRequest req) {
        if (!(req.getAttribute(PublicClient.ATTRIBUTE) instanceof PublicClient client)) {
            return problems.response(req, 401, null);
        }
        String raw = req.getRequestURI().substring(req.getContextPath().length());
        String rest = UriUtils.decode(raw, StandardCharsets.UTF_8).substring(BASE.length());
        Matcher m = PATH.matcher(rest);
        if (!m.matches()) {
            return notFound(req);
        }
        try {
            Context ctx = new Context(client, req, rest);
            Object body = route(ctx, m.group(1), m.group(2), m.group(3));
            return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(body);
        } catch (Rejected e) {
            if (e.status == 404) {
                return notFound(req);
            }
            Problem base = problems.build(req, 400, e.issues);
            return ResponseEntity.status(400).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(new Problem(base.type(), BAD_TITLE, 400, null, null, base.correlationId(), base.errors()));
        }
    }

    private Object route(Context ctx, String set, String id, String nav) {
        return switch (set) {
            case "Things" -> id == null ? ctx.collection(Kind.THING, ctx.visible().stream().map(this::thing).toList())
                    : thingNav(ctx, ctx.space(id), nav);
            case "Locations" -> nav != null ? missing()
                    : id == null ? ctx.collection(Kind.LOCATION, ctx.visible().stream().map(this::location).toList())
                    : ctx.entity(Kind.LOCATION, location(ctx.space(id)));
            case "Datastreams" -> id == null ? ctx.collection(Kind.DATASTREAM,
                    ctx.visible().stream().flatMap(s -> datastreams(ctx, s).stream()).toList())
                    : datastreamNav(ctx, ctx.flow(id), nav);
            case "ObservedProperties" -> nav != null ? missing()
                    : id == null ? ctx.collection(Kind.OBSERVED_PROPERTY, ctx.catalog().keySet().stream().map(this::observedProperty)
                    .toList()) : ctx.entity(Kind.OBSERVED_PROPERTY, observedProperty(ctx.variable(id)));
            case "Sensors" -> nav != null ? missing()
                    : id == null ? ctx.collection(Kind.SENSOR, ctx.catalog().keySet().stream().map(this::sensor).toList())
                    : ctx.entity(Kind.SENSOR, sensor(ctx.variable(id)));
            case "Observations" -> id == null || nav != null ? missing() : observation(ctx, id);
            default -> missing();
        };
    }

    private Object thingNav(Context ctx, UUID space, String nav) {
        if (nav == null) {
            return ctx.entity(Kind.THING, thing(space));
        }
        return switch (nav) {
            case "Locations" -> ctx.collection(Kind.LOCATION, List.of(location(space)));
            case "Datastreams" -> ctx.collection(Kind.DATASTREAM, datastreams(ctx, space));
            default -> missing();
        };
    }

    private Object datastreamNav(Context ctx, Flow ds, String nav) {
        if (nav == null) {
            return ctx.entity(Kind.DATASTREAM, datastream(ctx, ds));
        }
        if (!"Observations".equals(nav)) {
            return missing();
        }
        Options o = ctx.options(Kind.OBSERVATION);
        Instant to = o.le() == null ? hourFloor(clock.instant()).plus(Duration.ofHours(1)) : hourFloor(o.le()).plus(Duration.ofHours(1));
        Instant from = o.ge() == null ? to.minus(DEFAULT_WINDOW) : hourCeil(o.ge());
        List<Map<String, Object>> items = new ArrayList<>();
        if (from.isBefore(to)) {
            if (ChronoUnit.HOURS.between(from, to) > MAX_HOURS) {
                throw new Rejected(400, List.of(new FieldIssue("$filter", "El intervalo supera las 2000 horas; acórtalo.")));
            }
            items.addAll(observations(ctx, ds, from, to));
        }
        if (o.descending()) {
            Collections.reverse(items);
        }
        return ctx.collection(Kind.OBSERVATION, items);
    }

    private Object observation(Context ctx, String id) {
        String[] parts = id.split("~");
        if (parts.length != 3) {
            return missing();
        }
        Flow ds = ctx.flow(parts[0] + "~" + parts[1]);
        long epoch;
        try {
            epoch = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            return missing();
        }
        if (epoch % 3600 != 0) {
            return missing();
        }
        Instant hour = Instant.ofEpochSecond(epoch);
        List<Map<String, Object>> one = observations(ctx, ds, hour, hour.plus(Duration.ofHours(1)));
        return ctx.entity(Kind.OBSERVATION, one.getFirst());
    }

    /** Mismo cálculo que la serie horaria de la API pública: un punto por hora, la hora sin datos con result null y n = 0. */
    private List<Map<String, Object>> observations(Context ctx, Flow ds, Instant from, Instant to) {
        ZoneId zone = spaces.timezone(ds.space());
        PublicSeries.Range range = new PublicSeries.Range(from, to);
        List<Map<String, Object>> points;
        if (OCCUPANCY.equals(ds.code())) {
            points = PublicSeries.fill(PublicSeries.hourly(reads.occupancyByHour(ds.space(), from, to)), range, "hour", zone, false);
        } else {
            EnabledVariable v = spaces.enabledVariables(ds.space()).get(ds.code());
            points = PublicSeries.fill(PublicSeries.hourly(reads.readingsByHour(ds.space(), v.variableId(), from, to)), range, "hour",
                    zone, true);
        }
        String dsId = ds.id();
        return points.stream().map(p -> {
            Instant ts = Instant.parse((String) p.get("ts"));
            String obsId = dsId + "~" + ts.getEpochSecond();
            Map<String, Object> m = base(obsId, "Observations");
            m.put("phenomenonTime", ts + "/" + ts.plus(Duration.ofHours(1)));
            m.put("resultTime", null);
            m.put("result", p.get("mean"));
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("min", p.get("min"));
            params.put("max", p.get("max"));
            params.put("n", p.get("n"));
            m.put("parameters", params);
            m.put("Datastream@iot.navigationLink", link("Datastreams", dsId));
            m.put("_datastream", ds);
            return m;
        }).toList();
    }

    private Map<String, Object> thing(UUID space) {
        PublicReadModel.SpaceCard c = reads.space(space).orElseThrow(() -> new Rejected(404, null));
        Map<String, Object> m = base(space.toString(), "Things");
        m.put("name", c.name());
        m.put("description", "Espacio recreativo al aire libre con datos públicos agregados por hora.");
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("category", c.kind());
        props.put("timezone", c.timezone());
        props.put("capacity", c.capacity());
        m.put("properties", props);
        m.put("Locations@iot.navigationLink", link("Things", space.toString()) + "/Locations");
        m.put("Datastreams@iot.navigationLink", link("Things", space.toString()) + "/Datastreams");
        return m;
    }

    /** Ubicación aproximada: centro del contorno del espacio; sin contorno, la entidad va sin {@code location} [SUPUESTO]. */
    private Map<String, Object> location(UUID space) {
        PublicReadModel.SpaceCard c = reads.space(space).orElseThrow(() -> new Rejected(404, null));
        Map<String, Object> m = base(space.toString(), "Locations");
        m.put("name", c.name());
        m.put("description", "Centro aproximado del contorno del espacio.");
        m.put("encodingType", "application/geo+json");
        if (c.latitude() != null && c.longitude() != null) {
            Map<String, Object> point = new LinkedHashMap<>();
            point.put("type", "Point");
            point.put("coordinates", List.of(c.longitude(), c.latitude()));
            m.put("location", point);
        }
        return m;
    }

    /** Variables habilitadas del espacio, sin la de aforo del catálogo, más el aforo, que siempre se publica (como la API). */
    private List<Map<String, Object>> datastreams(Context ctx, UUID space) {
        return ctx.streams(space).stream().map(code -> datastream(ctx, new Flow(space, code))).toList();
    }

    private Map<String, Object> datastream(Context ctx, Flow ds) {
        String name = reads.space(ds.space()).map(PublicReadModel.SpaceCard::name).orElse("");
        Map<String, Object> m = base(ds.id(), "Datastreams");
        m.put("name", label(ds.code()) + " · " + name);
        m.put("description", "Agregado horario (media, mínimo, máximo y minutos con dato) de " + label(ds.code()).toLowerCase()
                + " en " + name + ".");
        m.put("observationType", MEASUREMENT);
        String unit = ctx.catalog().getOrDefault(ds.code(), "");
        String[] ucum = UNITS.getOrDefault(unit, new String[] {unit, "http://unitsofmeasure.org/ucum"});
        Map<String, Object> uom = new LinkedHashMap<>();
        uom.put("name", ucum[0]);
        uom.put("symbol", unit);
        uom.put("definition", ucum[1]);
        m.put("unitOfMeasurement", uom);
        m.put("phenomenonTime", null);
        m.put("Thing@iot.navigationLink", link("Things", ds.space().toString()));
        m.put("Sensor@iot.navigationLink", link("Sensors", ds.code()));
        m.put("ObservedProperty@iot.navigationLink", link("ObservedProperties", ds.code()));
        m.put("Observations@iot.navigationLink", link("Datastreams", ds.id()) + "/Observations");
        m.put("_datastream", ds);
        return m;
    }

    private Map<String, Object> observedProperty(String code) {
        Map<String, Object> m = base(code, "ObservedProperties");
        m.put("name", code);
        m.put("definition", "https://spazia.pe/variables#" + code);
        m.put("description", label(code));
        return m;
    }

    private Map<String, Object> sensor(String code) {
        Map<String, Object> m = base(code, "Sensors");
        m.put("name", "Medición de " + label(code).toLowerCase());
        m.put("description", "Clase genérica de medición de la plataforma; no identifica dispositivos.");
        m.put("encodingType", "text/plain");
        m.put("metadata", OCCUPANCY.equals(code)
                ? "Conteo de personas en el nodo de borde; solo se publican agregados horarios, nunca imágenes."
                : "Lecturas por minuto validadas contra el rango del catálogo y agregadas por hora.");
        return m;
    }

    private static String label(String code) {
        return LABELS.getOrDefault(code, code);
    }

    private static Map<String, Object> base(String id, String set) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("@iot.id", id);
        m.put("@iot.selfLink", link(set, id));
        return m;
    }

    private static String link(String set, String id) {
        return BASE + "/" + set + "('" + id + "')";
    }

    private static Instant hourFloor(Instant t) {
        return t.truncatedTo(ChronoUnit.HOURS);
    }

    private static Instant hourCeil(Instant t) {
        Instant f = hourFloor(t);
        return f.equals(t) ? f : f.plus(Duration.ofHours(1));
    }

    private static <T> T missing() {
        throw new Rejected(404, null);
    }

    private ResponseEntity<?> notFound(HttpServletRequest req) {
        Problem base = problems.build(req, 404, null);
        return ResponseEntity.status(404).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem(base.type(), "No encontramos lo que buscas", 404, null, null, base.correlationId(), null));
    }

    private static Set<String> props(String... names) {
        Set<String> s = new LinkedHashSet<>(ENTITY);
        s.addAll(Arrays.asList(names));
        return s;
    }

    /** Flujo de datos: espacio y código de variable. */
    record Flow(UUID space, String code) {
        String id() {
            return space + "~" + code;
        }
    }

    /** Estado de una petición: cliente, ámbito visible y opciones de consulta. */
    private final class Context {
        private final PublicClient client;
        private final HttpServletRequest req;
        private final String rest;
        private List<UUID> visible;
        private Map<String, String> catalog;

        Context(PublicClient client, HttpServletRequest req, String rest) {
            this.client = client;
            this.req = req;
            this.rest = rest;
        }

        List<UUID> visible() {
            if (visible == null) {
                visible = spaceQuery.publicDataSpaces(client.spaceIds());
            }
            return visible;
        }

        Map<String, String> catalog() {
            if (catalog == null) {
                catalog = new LinkedHashMap<>();
                spaceQuery.variableCatalog().forEach(v -> catalog.put(v.code(), v.unit()));
            }
            return catalog;
        }

        UUID space(String id) {
            try {
                UUID space = UUID.fromString(id);
                if (id.length() == 36 && visible().contains(space)) {
                    return space;
                }
            } catch (IllegalArgumentException e) {
                // Un id que no es UUID no existe: 404 como uno ajeno.
            }
            throw new Rejected(404, null);
        }

        String variable(String code) {
            if (!catalog().containsKey(code)) {
                throw new Rejected(404, null);
            }
            return code;
        }

        List<String> streams(UUID space) {
            List<String> codes = new ArrayList<>(spaces.enabledVariables(space).keySet().stream()
                    .filter(c -> !OCCUPANCY.equals(c)).toList());
            codes.add(OCCUPANCY);
            Collections.sort(codes);
            return codes;
        }

        Flow flow(String id) {
            int sep = id.indexOf('~');
            if (sep < 0) {
                throw new Rejected(404, null);
            }
            UUID space = space(id.substring(0, sep));
            String code = id.substring(sep + 1);
            if (!streams(space).contains(code)) {
                throw new Rejected(404, null);
            }
            return new Flow(space, code);
        }

        Options options(Kind kind) {
            List<FieldIssue> issues = new ArrayList<>();
            int top = integer("$top", 100, 1, 100, issues);
            int skip = integer("$skip", 0, 0, Integer.MAX_VALUE, issues);
            String rawCount = req.getParameter("$count");
            boolean count = "true".equals(rawCount);
            if (rawCount != null && !count && !"false".equals(rawCount)) {
                issues.add(new FieldIssue("$count", "Usa true o false."));
            }
            Set<String> select = names("$select", SELECT, PROPERTIES.get(kind), issues);
            Set<String> expand = names("$expand", EXPAND, EXPANDABLE.getOrDefault(kind, Set.of()), issues);
            String order = req.getParameter("$orderby");
            if (order != null && !order.equals("phenomenonTime asc") && !order.equals("phenomenonTime desc")) {
                issues.add(new FieldIssue("$orderby", "Solo se ordena por phenomenonTime asc o desc."));
            }
            Instant ge = null;
            Instant le = null;
            String filter = req.getParameter("$filter");
            if (filter != null) {
                Matcher f = FILTER.matcher(filter);
                if (!f.matches() || (f.group(3) != null && f.group(1).equals(f.group(3)))) {
                    issues.add(new FieldIssue("$filter", "Solo se filtra por phenomenonTime con ge o le y un instante ISO 8601."));
                } else {
                    for (int g = 1; g <= 3 && f.group(g) != null; g += 2) {
                        Instant t = instant(f.group(g + 1));
                        if (t == null) {
                            issues.add(new FieldIssue("$filter", "El instante no es una fecha ISO 8601 válida."));
                        } else if ("ge".equals(f.group(g))) {
                            ge = t;
                        } else {
                            le = t;
                        }
                    }
                }
            }
            if (!issues.isEmpty()) {
                throw new Rejected(400, issues);
            }
            return new Options(top, skip, count, select, expand, "phenomenonTime desc".equals(order), ge, le);
        }

        Map<String, Object> entity(Kind kind, Map<String, Object> m) {
            return shape(kind, m, options(kind));
        }

        Map<String, Object> collection(Kind kind, List<Map<String, Object>> all) {
            Options o = options(kind);
            int from = (int) Math.min(all.size(), (long) o.skip());
            int to = (int) Math.min(all.size(), (long) from + o.top());
            Map<String, Object> body = new LinkedHashMap<>();
            if (o.count()) {
                body.put("@iot.count", all.size());
            }
            if (to < all.size()) {
                body.put("@iot.nextLink", next(to, o.top()));
            }
            body.put("value", all.subList(from, to).stream().map(m -> shape(kind, m, o)).toList());
            return body;
        }

        /** Expande un nivel y recorta a {@code $select}; las claves internas ({@code _}) nunca salen. */
        private Map<String, Object> shape(Kind kind, Map<String, Object> m, Options o) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : m.entrySet()) {
                String key = e.getKey();
                if (key.startsWith("_")) {
                    continue;
                }
                String nav = key.endsWith("@iot.navigationLink") ? key.substring(0, key.indexOf('@')) : key;
                if (o.select().isEmpty() || o.select().contains(nav)) {
                    out.put(key, e.getValue());
                }
            }
            for (String x : o.expand()) {
                out.put(x, expanded(kind, x, m));
            }
            return out;
        }

        private Object expanded(Kind kind, String nav, Map<String, Object> m) {
            Function<Map<String, Object>, Map<String, Object>> plain = this::strip;
            return switch (kind) {
                case THING -> {
                    UUID space = UUID.fromString((String) m.get("@iot.id"));
                    yield "Locations".equals(nav) ? List.of(plain.apply(location(space)))
                            : SensorThingsController.this.datastreams(this, space).stream().map(plain).toList();
                }
                case DATASTREAM -> {
                    Flow ds = (Flow) m.get("_datastream");
                    yield switch (nav) {
                        case "Thing" -> plain.apply(thing(ds.space()));
                        case "Sensor" -> plain.apply(sensor(ds.code()));
                        default -> plain.apply(observedProperty(ds.code()));
                    };
                }
                case OBSERVATION -> plain.apply(SensorThingsController.this.datastream(this, (Flow) m.get("_datastream")));
                default -> missing();
            };
        }

        private Map<String, Object> strip(Map<String, Object> m) {
            Map<String, Object> out = new LinkedHashMap<>(m);
            out.keySet().removeIf(k -> k.startsWith("_"));
            return out;
        }

        private Set<String> names(String param, Pattern pattern, Set<String> allowed, List<FieldIssue> issues) {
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

        private int integer(String param, int fallback, int min, int max, List<FieldIssue> issues) {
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

        /** Enlace a la página siguiente: conserva las opciones de la consulta y avanza {@code $skip}. */
        private String next(int skip, int top) {
            StringBuilder q = new StringBuilder(BASE).append(rest).append('?');
            for (String p : List.of("$count", "$select", "$expand", "$orderby", "$filter")) {
                Optional.ofNullable(req.getParameter(p)).ifPresent(v -> q.append(p).append('=').append(encode(v)).append('&'));
            }
            return q.append("$skip=").append(skip).append("&$top=").append(top).toString();
        }
    }

    private static String encode(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Instant instant(String raw) {
        try {
            return OffsetDateTime.parse(raw).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
