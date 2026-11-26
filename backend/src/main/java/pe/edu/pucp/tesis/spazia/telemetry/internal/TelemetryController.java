package pe.edu.pucp.tesis.spazia.telemetry.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.ETags;
import pe.edu.pucp.tesis.spazia.shared.SeriesCache;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code getCurrentConditions} y {@code getSeries} (RF-07, RF-08, R19 a R22): autorizan por espacio en el servidor (INV-05, DLT-037) y
 * responden con {@code ETag} y 304 para el sondeo de respaldo. Las series usan la caché en proceso que invalida la ingesta.
 */
@RestController
class TelemetryController {

    private static final Set<String> READ_ROLES = Set.of("user", "operator", "admin");
    private static final long CURRENT_WINDOW_S = 30;
    private static final Duration MAX_RANGE = Duration.ofDays(5 * 366L);

    private final TelemetryQuery query;
    private final SpaceAccessPolicy access;
    private final ProblemFactory problems;
    private final Clock clock;
    private final SeriesCache cache;
    private final JsonMapper json;

    TelemetryController(TelemetryQuery query, SpaceAccessPolicy access, ProblemFactory problems, Clock clock, SeriesCache cache,
                        JsonMapper json) {
        this.query = query;
        this.access = access;
        this.problems = problems;
        this.clock = clock;
        this.cache = cache;
        this.json = json;
    }

    @GetMapping("/api/v1/spaces/{space_id}/current")
    ResponseEntity<?> current(@PathVariable("space_id") UUID spaceId,
                              @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch,
                              HttpServletRequest request) {
        ResponseEntity<?> denied = deny(spaceId, request);
        SpaceProfile profile = denied == null ? query.profile(spaceId).orElse(null) : null;
        if (denied != null || profile == null) {
            return denied != null ? denied : problems.response(request, 404, null);
        }
        TelemetryQuery.Current c = query.current(spaceId, profile);
        // La edad cambia con el reloj: el validador incluye una ventana de 30 s para que un 304 nunca congele «hace cuánto» (VI-02).
        List<String> parts = new ArrayList<>(List.of(String.valueOf(c.version()),
                String.valueOf(clock.instant().getEpochSecond() / CURRENT_WINDOW_S)));
        c.states().forEach(s -> parts.add(s.code() + ":" + s.stale()));
        TelemetryQuery.Occupancy o = c.occupancy();
        parts.add("occ:" + o.count() + ":" + o.countLow() + ":" + o.countHigh() + ":" + o.level() + ":" + o.ts() + ":" + o.quality());
        String etag = ETags.of(parts.toArray(String[]::new));
        return ETags.respond(ETags.matches(ifNoneMatch, etag) ? null : json.writeValueAsString(currentView(c)), etag, ifNoneMatch);
    }

    @GetMapping("/api/v1/spaces/{space_id}/series")
    ResponseEntity<?> series(@PathVariable("space_id") UUID spaceId,
                             @RequestParam(name = "variable", required = false) String variable,
                             @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to,
                             @RequestParam(name = "granularity", required = false) String granularity,
                             @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch,
                             HttpServletRequest request) {
        ResponseEntity<?> denied = deny(spaceId, request);
        SpaceProfile profile = denied == null ? query.profile(spaceId).orElse(null) : null;
        if (denied != null || profile == null) {
            return denied != null ? denied : problems.response(request, 404, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Instant end = parse(to, clock.instant().truncatedTo(ChronoUnit.MINUTES), "to", issues);
        Instant start = parse(from, end.minus(Duration.ofHours(24)), "from", issues);
        TelemetryQuery.Granularity g = granularity(granularity, issues);
        EnabledVariable chosen = variable == null ? null : query.variable(spaceId, variable).orElse(null);
        if (chosen == null) {
            issues.add(new FieldIssue("variable", variable == null ? "Indica la variable."
                    : "La variable no está habilitada en este espacio."));
        }
        if (!start.isBefore(end)) {
            issues.add(new FieldIssue("from", "El inicio debe ser anterior al fin."));
        }
        if (issues.isEmpty() && start.isBefore(end.minus(MAX_RANGE))) {
            issues.add(new FieldIssue("from", "El rango no puede superar 5 años."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        String detail = "series|" + variable + "|" + start + "|" + end + "|" + g;
        SeriesCache.Entry entry = cache.get(spaceId, detail, () -> {
            String body = json.writeValueAsString(seriesView(query.series(spaceId, chosen, profile.timezone(), start, end, g)));
            return new SeriesCache.Entry(body, ETags.of(body));
        });
        return ETags.respond(entry.body(), entry.etag(), ifNoneMatch);
    }

    /** 404 si el espacio no es visible, 403 si está fuera de alcance (DLT-037); nulo si se permite. */
    private ResponseEntity<?> deny(UUID spaceId, HttpServletRequest request) {
        return switch (access.check(spaceId, READ_ROLES)) {
            case NOT_VISIBLE -> problems.response(request, 404, null);
            case FORBIDDEN -> problems.response(request, 403, null);
            case ALLOWED -> null;
        };
    }

    private static Instant parse(String text, Instant fallback, String field, List<FieldIssue> issues) {
        if (text == null) {
            return fallback;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "Usa fecha y hora con formato ISO 8601 en UTC."));
            return fallback;
        }
    }

    private static TelemetryQuery.Granularity granularity(String text, List<FieldIssue> issues) {
        if (text == null) {
            return null;
        }
        for (TelemetryQuery.Granularity g : TelemetryQuery.Granularity.values()) {
            if (g.code().equals(text)) {
                return g;
            }
        }
        issues.add(new FieldIssue("granularity", "La resolución debe ser minute, hour o day."));
        return null;
    }

    static Map<String, Object> currentView(TelemetryQuery.Current c) {
        List<Map<String, Object>> variables = new ArrayList<>();
        for (TelemetryQuery.State s : c.states()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", s.code());
            m.put("value", s.value());
            m.put("category", s.category());
            m.put("ts", s.ts().toString());
            m.put("stale", s.stale());
            m.put("age_s", s.ageSeconds());
            variables.add(m);
        }
        TelemetryQuery.Occupancy o = c.occupancy();
        Map<String, Object> occ = new LinkedHashMap<>();
        occ.put("count", o.count());
        occ.put("count_low", o.countLow());
        occ.put("count_high", o.countHigh());
        occ.put("level", o.level());
        occ.put("ts", o.ts() == null ? null : o.ts().toString());
        occ.put("quality", o.quality());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("space_id", c.spaceId());
        out.put("variables", variables);
        out.put("occupancy", occ);
        out.put("condition_index", conditionIndex(c));
        out.put("version", c.version());
        return out;
    }

    /** Índice de condición (FE-40): nulo si el espacio no mide IUV ni temperatura; un valor vencido ya llega como «sin dato» (INV-03). */
    private static Map<String, Object> conditionIndex(TelemetryQuery.Current c) {
        Map<String, TelemetryQuery.State> byCode = new java.util.HashMap<>();
        c.states().forEach(s -> byCode.put(s.code(), s));
        if (!byCode.containsKey("uv_index") && !byCode.containsKey("temperature")) {
            return null;
        }
        ComfortIndex.Result r = ComfortIndex.compute(value(byCode, "uv_index"), value(byCode, "temperature"),
                value(byCode, "relative_humidity"), c.occupancy().level());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", r.level() == null ? null : r.level().code());
        m.put("determined_by", r.determinedBy());
        m.put("uv_level", r.uvLevel() == null ? null : r.uvLevel().code());
        m.put("heat_level", r.heatLevel() == null ? null : r.heatLevel().code());
        m.put("occupancy_step", r.occupancyStep());
        return m;
    }

    private static Double value(Map<String, TelemetryQuery.State> byCode, String code) {
        TelemetryQuery.State s = byCode.get(code);
        return s == null ? null : s.value();
    }

    private static Map<String, Object> seriesView(TelemetryQuery.Series s) {
        List<Map<String, Object>> points = new ArrayList<>();
        for (TelemetryQuery.Point p : s.points()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ts", p.ts().toString());
            m.put("mean", p.mean());
            m.put("min", p.min());
            m.put("max", p.max());
            m.put("n", p.n());
            points.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("variable", s.variable());
        out.put("granularity", s.granularity().code());
        out.put("unit", s.unit());
        out.put("points", points);
        out.put("completeness", s.completeness());
        out.put("next_cursor", null);
        return out;
    }
}
