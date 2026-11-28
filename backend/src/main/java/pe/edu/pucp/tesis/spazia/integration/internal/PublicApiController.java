package pe.edu.pucp.tesis.spazia.integration.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.api.query.BookingQuery;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.ETags;
import pe.edu.pucp.tesis.spazia.shared.OccupancyView;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * API pública de solo lectura {@code /api/public/v1} (SPEC-022 R4, R6; CP-23): entrega solo agregados por hora o día y el estado
 * actual, nunca filas crudas, personas ni identificadores de dispositivos. El filtro de la clave ya validó cliente, cuota, alcance y
 * espacio antes de llegar aquí; cada método vuelve a exigir el cliente y su espacio (INV-05): sin ellos no responde datos.
 */
@RestController
@RequestMapping("/api/public/v1/spaces")
class PublicApiController {

    static final Duration STALE_AFTER = Duration.ofMinutes(15);
    private static final int MAX_POINTS = 2000;

    private final PublicReadModel reads;
    private final SpaceDirectory spaces;
    private final ReadingsView readings;
    private final OccupancyView occupancy;
    private final BookingQuery booking;
    private final ProblemFactory problems;
    private final Clock clock;

    PublicApiController(PublicReadModel reads, SpaceDirectory spaces, ReadingsView readings, OccupancyView occupancy,
                        BookingQuery booking, ProblemFactory problems, Clock clock) {
        this.reads = reads;
        this.spaces = spaces;
        this.readings = readings;
        this.occupancy = occupancy;
        this.booking = booking;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping
    ResponseEntity<?> list(@RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", defaultValue = "50") String rawLimit, HttpServletRequest req) {
        PublicClient client = (PublicClient) req.getAttribute(PublicClient.ATTRIBUTE);
        if (client == null) {
            return problems.response(req, 401, null);
        }
        Integer limit = intIn(rawLimit, 1, 100);
        UUID after = null;
        try {
            after = cursor == null ? null : Cursor.decode(cursor).id();
        } catch (RuntimeException e) {
            return bad(req, "cursor", "El cursor no es válido.");
        }
        if (limit == null) {
            return bad(req, "limit", "Usa un valor entre 1 y 100.");
        }
        List<PublicReadModel.SpaceCard> page = reads.spaces(client.spaceIds(), after, limit + 1);
        String next = page.size() > limit ? new Cursor(Instant.EPOCH, page.get(limit - 1).id()).encode() : null;
        List<Map<String, Object>> items = page.stream().limit(limit).map(this::card).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("next_cursor", next);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{space_id}")
    ResponseEntity<?> one(@PathVariable("space_id") UUID space, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(req, space);
        if (denied != null) {
            return denied;
        }
        return reads.space(space).<ResponseEntity<?>>map(c -> ResponseEntity.ok(card(c)))
                .orElseGet(() -> problems.response(req, 404, null));
    }

    @GetMapping("/{space_id}/current")
    ResponseEntity<?> current(@PathVariable("space_id") UUID space,
                              @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch,
                              HttpServletRequest req) {
        ResponseEntity<?> denied = deny(req, space);
        if (denied != null) {
            return denied;
        }
        Instant now = clock.instant();
        List<Map<String, Object>> vars = new ArrayList<>();
        StringBuilder version = new StringBuilder(space.toString());
        for (EnabledVariable v : spaces.enabledVariables(space).values().stream()
                .sorted(Comparator.comparing(EnabledVariable::code)).toList()) {
            var latest = readings.latest(space, v.code());
            Long age = latest.map(l -> Math.max(0, Duration.between(l.ts(), now).toSeconds())).orElse(null);
            boolean stale = age == null || age > STALE_AFTER.toSeconds();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", v.code());
            m.put("value", stale ? null : latest.get().value());
            m.put("unit", spaces.variableUnit(v.variableId()));
            m.put("category", null);
            m.put("ts", latest.map(l -> l.ts().toString()).orElse(null));
            m.put("age_s", age);
            m.put("stale", stale);
            vars.add(m);
            version.append('|').append(v.code()).append(latest.map(l -> l.ts().toString()).orElse("-"));
        }
        Map<String, Object> occ = new LinkedHashMap<>();
        var snapshot = occupancy.latest(space);
        Long occAge = snapshot.map(s -> Math.max(0, Duration.between(s.ts(), now).toSeconds())).orElse(null);
        occ.put("level", snapshot.map(s -> s.level()).orElse(null));
        occ.put("count", snapshot.map(s -> s.count()).orElse(null));
        occ.put("ts", snapshot.map(s -> s.ts().toString()).orElse(null));
        occ.put("age_s", occAge);
        version.append("|occ").append(snapshot.map(s -> s.ts().toString()).orElse("-"));
        String etag = ETags.of(version.toString());
        if (ETags.matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(304).eTag(etag).build();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("space_id", space.toString());
        body.put("generated_at", now.truncatedTo(ChronoUnit.SECONDS).toString());
        body.put("variables", vars);
        body.put("occupancy", occ);
        return ResponseEntity.ok().eTag(etag).body(body);
    }

    @GetMapping("/{space_id}/series")
    ResponseEntity<?> series(@PathVariable("space_id") UUID space, @RequestParam(name = "variable", required = false) String code,
                             @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to,
                             @RequestParam(name = "step", defaultValue = "hour") String step, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(req, space);
        if (denied != null) {
            return denied;
        }
        EnabledVariable v = code == null ? null : spaces.enabledVariables(space).get(code);
        if (v == null) {
            return bad(req, "variable", "Elige una variable habilitada en el espacio.");
        }
        return window(req, space, from, to, step, (range, zone) -> {
            List<PublicSeries.Bucket> rows = "hour".equals(step)
                    ? PublicSeries.hourly(reads.readingsByHour(space, v.variableId(), range.from(), range.to()))
                    : PublicSeries.daily(reads.readingsByDay(space, v.variableId(), range.fromDay(zone), range.toDay(zone)), zone);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("space_id", space.toString());
            body.put("variable", v.code());
            body.put("step", step);
            body.put("points", PublicSeries.fill(rows, range, step, zone, true));
            return body;
        });
    }

    @GetMapping("/{space_id}/occupancy/series")
    ResponseEntity<?> occupancySeries(@PathVariable("space_id") UUID space,
                                      @RequestParam(name = "from", required = false) String from,
                                      @RequestParam(name = "to", required = false) String to,
                                      @RequestParam(name = "step", defaultValue = "hour") String step, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(req, space);
        if (denied != null) {
            return denied;
        }
        return window(req, space, from, to, step, (range, zone) -> {
            List<PublicSeries.Bucket> rows = "hour".equals(step)
                    ? PublicSeries.hourly(reads.occupancyByHour(space, range.from(), range.to()))
                    : PublicSeries.daily(reads.occupancyByDay(space, range.fromDay(zone), range.toDay(zone)), zone);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("space_id", space.toString());
            body.put("step", step);
            body.put("points", PublicSeries.fill(rows, range, step, zone, false));
            return body;
        });
    }

    @GetMapping("/{space_id}/availability")
    ResponseEntity<?> availability(@PathVariable("space_id") UUID space,
                                   @RequestParam(name = "date", required = false) String rawDate, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(req, space);
        if (denied != null) {
            return denied;
        }
        LocalDate date;
        try {
            date = LocalDate.parse(rawDate == null ? "" : rawDate);
        } catch (DateTimeParseException e) {
            return bad(req, "date", "Usa una fecha con formato AAAA-MM-DD.");
        }
        List<Map<String, Object>> slots = booking.availability(space, date).stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("start", s.start().toString());
            m.put("end", s.end().toString());
            m.put("status", switch (s.state()) {
                case "free" -> "free";
                case "reserved", "event" -> "reserved";
                default -> "blocked";
            });
            return m;
        }).toList();
        return ResponseEntity.ok(Map.of("space_id", space.toString(), "date", date.toString(), "slots", slots));
    }

    @GetMapping("/{space_id}/events")
    ResponseEntity<?> events(@PathVariable("space_id") UUID space, @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(req, space);
        if (denied != null) {
            return denied;
        }
        PublicSeries.Range range = PublicSeries.Range.parse(from, to);
        if (range == null || range.span().compareTo(Duration.ofDays(92)) > 0) {
            return bad(req, "from", "Indica un rango válido de hasta 92 días.");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        booking.events(space, range.from(), range.to(), true).forEach(e ->
                items.add(item("event", (String) e.get("title"), e.get("starts_at"), e.get("ends_at"))));
        booking.closures(space, range.from(), range.to()).forEach(c -> {
            boolean maintenance = "maintenance".equals(c.get("reason"));
            items.add(item(maintenance ? "maintenance" : "closure", maintenance ? "Cierre por mantenimiento" : "Espacio cerrado",
                    c.get("starts_at"), c.get("ends_at")));
        });
        items.sort(Comparator.comparing(m -> (String) m.get("start")));
        return ResponseEntity.ok(Map.of("items", items));
    }

    private ResponseEntity<?> window(HttpServletRequest req, UUID space, String from, String to, String step,
                                     java.util.function.BiFunction<PublicSeries.Range, ZoneId, Map<String, Object>> body) {
        if (!"hour".equals(step) && !"day".equals(step)) {
            return bad(req, "step", "Usa hour o day.");
        }
        PublicSeries.Range range = PublicSeries.Range.parse(from, to);
        if (range == null) {
            return bad(req, "from", "Indica from y to en ISO 8601, con from anterior a to.");
        }
        ZoneId zone = spaces.timezone(space);
        if (PublicSeries.count(range, step, zone) > MAX_POINTS) {
            return bad(req, "to", "El rango pedido supera los 2000 puntos; acórtalo o usa una agregación diaria.");
        }
        // La consulta por hora parte de la hora que contiene a from; si no, ese primer punto saldría vacío habiendo datos.
        return ResponseEntity.ok(body.apply("hour".equals(step)
                ? new PublicSeries.Range(range.from().truncatedTo(ChronoUnit.HOURS), range.to()) : range, zone));
    }

    /** Segunda barrera tras el filtro: sin cliente autenticado, 401; un espacio fuera de su lista no existe (404). */
    private ResponseEntity<?> deny(HttpServletRequest req, UUID space) {
        if (!(req.getAttribute(PublicClient.ATTRIBUTE) instanceof PublicClient client)) {
            return problems.response(req, 401, null);
        }
        return client.covers(space) ? null : problems.response(req, 404, null);
    }

    private static Map<String, Object> item(String kind, String title, Object start, Object end) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("title", title == null || title.isBlank() ? "Evento" : title);
        m.put("start", start);
        m.put("end", end);
        return m;
    }

    private Map<String, Object> card(PublicReadModel.SpaceCard c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("space_id", c.id().toString());
        m.put("name", c.name());
        m.put("category", c.kind());
        m.put("timezone", c.timezone());
        m.put("latitude", c.latitude());
        m.put("longitude", c.longitude());
        m.put("capacity", c.capacity());
        m.put("variables", spaces.enabledVariables(c.id()).keySet().stream().sorted().toList());
        return m;
    }

    private ResponseEntity<?> bad(HttpServletRequest req, String field, String message) {
        return problems.response(req, 400, List.of(new FieldIssue(field, message)));
    }

    private static Integer intIn(String raw, int min, int max) {
        try {
            int v = Integer.parseInt(raw);
            return v < min || v > max ? null : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
