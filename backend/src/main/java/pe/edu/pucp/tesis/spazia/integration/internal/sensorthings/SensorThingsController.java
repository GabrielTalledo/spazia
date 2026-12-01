package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import static pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.missing;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeDirectory.PublicNode;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicClient;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicReadModel;
import pe.edu.pucp.tesis.spazia.integration.internal.PublicSeries;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsMapper.Flow;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.Kind;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.Options;
import pe.edu.pucp.tesis.spazia.integration.internal.sensorthings.SensorThingsQuery.Rejected;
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
 * 405, {@link SensorThingsGate}. Un id fuera del ámbito o inexistente responde 404 igual que uno ajeno. Este controlador solo
 * enruta; la consulta la valida {@link SensorThingsQuery}, las entidades las arma {@link SensorThingsMapper} y la forma de la
 * respuesta, {@link SensorThingsRequest}. La variante {@code /api/sta/v1.1} (Things = nodos) reutiliza {@link #serve}.
 */
@RestController
public class SensorThingsController {

    static final String BASE = "/sensorthings/v1.1";
    private static final String BAD_TITLE = "Esta consulta no está disponible en la fachada";
    private static final int MAX_HOURS = 2000;
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);
    private static final Pattern PATH = Pattern.compile("^/([A-Za-z]+)(?:\\('([A-Za-z0-9_~-]{1,120})'\\))?(?:/([A-Za-z]+))?$");

    private final PublicReadModel reads;
    private final PublicSpaceQuery spaceQuery;
    private final SpaceDirectory spaces;
    private final SensorThingsMapper mapper;
    private final ProblemFactory problems;
    private final Clock clock;

    SensorThingsController(PublicReadModel reads, PublicSpaceQuery spaceQuery, SpaceDirectory spaces, SensorThingsMapper mapper,
                           ProblemFactory problems, Clock clock) {
        this.reads = reads;
        this.spaceQuery = spaceQuery;
        this.spaces = spaces;
        this.mapper = mapper;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping(BASE + "/**")
    ResponseEntity<?> get(HttpServletRequest req) {
        return serve(req, BASE, null);
    }

    /**
     * Atiende una consulta bajo {@code base}. Con {@code nodes} nulo cada Thing es un espacio; si no, cada Thing es uno de los nodos
     * que entrega para los espacios visibles.
     */
    public ResponseEntity<?> serve(HttpServletRequest req, String base, Function<List<UUID>, List<PublicNode>> nodes) {
        if (!(req.getAttribute(PublicClient.ATTRIBUTE) instanceof PublicClient client)) {
            return problems.response(req, 401, null);
        }
        String raw = req.getRequestURI().substring(req.getContextPath().length());
        String rest = UriUtils.decode(raw, StandardCharsets.UTF_8).substring(base.length());
        Matcher m = PATH.matcher(rest);
        if (!m.matches()) {
            return notFound(req);
        }
        try {
            SensorThingsRequest ctx = new SensorThingsRequest(client, req, rest, reads, spaceQuery, spaces, mapper.at(base),
                    nodes);
            Object body = route(ctx, m.group(1), m.group(2), m.group(3));
            return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(body);
        } catch (Rejected e) {
            if (e.status() == 404) {
                return notFound(req);
            }
            Problem problem = problems.build(req, 400, e.issues());
            return ResponseEntity.status(400).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(new Problem(problem.type(), BAD_TITLE, 400, null, null, problem.correlationId(), problem.errors()));
        }
    }

    private Object route(SensorThingsRequest ctx, String set, String id, String nav) {
        return switch (set) {
            case "Things" -> id == null ? ctx.collection(Kind.THING, ctx.things()) : thingNav(ctx, ctx.thingById(id), nav);
            case "Locations" -> nav != null ? missing()
                    : id == null ? ctx.collection(Kind.LOCATION, ctx.visible().stream().map(ctx::location).toList())
                    : ctx.entity(Kind.LOCATION, ctx.location(ctx.space(id)));
            case "Datastreams" -> id == null ? ctx.collection(Kind.DATASTREAM,
                    ctx.visible().stream().flatMap(s -> ctx.datastreams(s).stream()).toList())
                    : datastreamNav(ctx, ctx.flow(id), nav);
            case "ObservedProperties" -> nav != null ? missing()
                    : id == null ? ctx.collection(Kind.OBSERVED_PROPERTY, ctx.catalog().keySet().stream()
                    .map(ctx.mapper()::observedProperty).toList())
                    : ctx.entity(Kind.OBSERVED_PROPERTY, ctx.mapper().observedProperty(ctx.variable(id)));
            case "Sensors" -> nav != null ? missing()
                    : id == null ? ctx.collection(Kind.SENSOR, ctx.catalog().keySet().stream().map(ctx.mapper()::sensor).toList())
                    : ctx.entity(Kind.SENSOR, ctx.mapper().sensor(ctx.variable(id)));
            case "Observations" -> id == null || nav != null ? missing() : observation(ctx, id);
            default -> missing();
        };
    }

    private Object thingNav(SensorThingsRequest ctx, Map<String, Object> thing, String nav) {
        if (nav == null) {
            return ctx.entity(Kind.THING, thing);
        }
        UUID space = (UUID) thing.get("_space");
        return switch (nav) {
            case "Locations" -> ctx.collection(Kind.LOCATION, List.of(ctx.location(space)));
            case "Datastreams" -> ctx.collection(Kind.DATASTREAM, ctx.datastreams(space));
            default -> missing();
        };
    }

    private Object datastreamNav(SensorThingsRequest ctx, Flow ds, String nav) {
        if (nav == null) {
            return ctx.entity(Kind.DATASTREAM, ctx.datastream(ds));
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

    private Object observation(SensorThingsRequest ctx, String id) {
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
    private List<Map<String, Object>> observations(SensorThingsRequest ctx, Flow ds, Instant from, Instant to) {
        ZoneId zone = spaces.timezone(ds.space());
        PublicSeries.Range range = new PublicSeries.Range(from, to);
        List<Map<String, Object>> points;
        if (SensorThingsMapper.OCCUPANCY.equals(ds.code())) {
            points = PublicSeries.fill(PublicSeries.hourly(reads.occupancyByHour(ds.space(), from, to)), range, "hour", zone, false);
        } else {
            EnabledVariable v = ctx.enabled(ds.space()).get(ds.code());
            points = PublicSeries.fill(PublicSeries.hourly(reads.readingsByHour(ds.space(), v.variableId(), from, to)), range, "hour",
                    zone, true);
        }
        return points.stream().map(p -> ctx.mapper().observation(ds, p)).toList();
    }

    private static Instant hourFloor(Instant t) {
        return t.truncatedTo(ChronoUnit.HOURS);
    }

    private static Instant hourCeil(Instant t) {
        Instant f = hourFloor(t);
        return f.equals(t) ? f : f.plus(Duration.ofHours(1));
    }

    private ResponseEntity<?> notFound(HttpServletRequest req) {
        Problem base = problems.build(req, 404, null);
        return ResponseEntity.status(404).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem(base.type(), "No encontramos lo que buscas", 404, null, null, base.correlationId(), null));
    }
}
