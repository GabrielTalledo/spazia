package pe.edu.pucp.tesis.spazia.occupancy.internal;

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
import org.springframework.web.bind.annotation.RequestHeader;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.ETags;
import pe.edu.pucp.tesis.spazia.shared.SeriesCache;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * {@code getOccupancySeries} (RF-08): serie de ocupación de una zona con a lo sumo 500 puntos. Autoriza por espacio en el servidor
 * (INV-05, DLT-037: 404 si no es visible, 403 si está fuera de alcance). Sin {@code from}/{@code to}, las últimas 24 horas; sin zona suma
 * las zonas por instante. Respuesta con {@code ETag} y caché en proceso invalidada por la ingesta (R22).
 */
@RestController
class OccupancyController {

    private static final Set<String> READ_ROLES = Set.of("user", "operator", "admin");
    private static final Duration MAX_RANGE = Duration.ofDays(5 * 366L);

    private final OccupancyQuery query;
    private final SpaceAccessPolicy access;
    private final ProblemFactory problems;
    private final Clock clock;
    private final SeriesCache cache;
    private final JsonMapper json;

    OccupancyController(OccupancyQuery query, SpaceAccessPolicy access, ProblemFactory problems, Clock clock, SeriesCache cache,
                        JsonMapper json) {
        this.cache = cache;
        this.json = json;
        this.query = query;
        this.access = access;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/occupancy/series")
    ResponseEntity<?> series(@PathVariable("space_id") UUID spaceId,
                             @RequestParam(name = "zone_id", required = false) UUID zoneId,
                             @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to,
                             @RequestParam(name = "granularity", required = false) String granularity,
                             @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch,
                             HttpServletRequest request) {
        switch (access.check(spaceId, READ_ROLES)) {
            case NOT_VISIBLE -> {
                return problems.response(request, 404, null);
            }
            case FORBIDDEN -> {
                return problems.response(request, 403, null);
            }
            default -> {
            }
        }
        List<FieldIssue> issues = new ArrayList<>();
        Instant end = parse(to, clock.instant().truncatedTo(ChronoUnit.MINUTES), "to", issues);
        Instant start = parse(from, end.minus(Duration.ofHours(24)), "from", issues);
        OccupancyQuery.Granularity g = granularity(granularity, issues);
        if (!start.isBefore(end)) {
            issues.add(new FieldIssue("from", "El inicio debe ser anterior al fin."));
        }
        if (issues.isEmpty() && start.isBefore(end.minus(MAX_RANGE))) {
            issues.add(new FieldIssue("from", "El rango no puede superar 5 años."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        String detail = "occupancy|" + zoneId + "|" + start + "|" + end + "|" + g;
        SeriesCache.Entry entry = cache.get(spaceId, detail, () -> {
            String body = json.writeValueAsString(view(query.series(spaceId, zoneId, start, end, g)));
            return new SeriesCache.Entry(body, ETags.of(body));
        });
        return ETags.respond(entry.body(), entry.etag(), ifNoneMatch);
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

    private static OccupancyQuery.Granularity granularity(String text, List<FieldIssue> issues) {
        if (text == null) {
            return null;
        }
        for (OccupancyQuery.Granularity g : OccupancyQuery.Granularity.values()) {
            if (g.code().equals(text)) {
                return g;
            }
        }
        issues.add(new FieldIssue("granularity", "La resolución debe ser minute, hour o day."));
        return null;
    }

    private static Map<String, Object> view(OccupancyQuery.Series s) {
        List<Map<String, Object>> points = new ArrayList<>();
        for (OccupancyQuery.Point p : s.points()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ts", p.ts().toString());
            m.put("mean", p.mean());
            m.put("max", p.max());
            m.put("n_valid", p.nValid());
            m.put("n_expected", p.nExpected());
            points.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("zone_id", s.zoneId());
        out.put("granularity", s.granularity().code());
        out.put("points", points);
        out.put("next_cursor", null);
        return out;
    }
}
