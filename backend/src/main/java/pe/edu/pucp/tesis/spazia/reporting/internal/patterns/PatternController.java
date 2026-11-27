package pe.edu.pucp.tesis.spazia.reporting.internal.patterns;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Ruta de patrones por espacio (FE-76, DLT-036): la persona usuaria solo pide el perfil horario; el mapa día × hora, el día de
 * semana y la semana son del personal (IND-05). La variable debe estar habilitada en el espacio.
 */
@RestController
class PatternController {

    private static final Duration DEFAULT_RANGE = Duration.ofDays(28);
    private static final Duration MAX_RANGE = Duration.ofDays(731);

    private final ReportingAccess access;
    private final PatternService service;
    private final SpaceDirectory spaces;
    private final Clock clock;

    PatternController(ReportingAccess access, PatternService service, SpaceDirectory spaces, Clock clock) {
        this.access = access;
        this.service = service;
        this.spaces = spaces;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/patterns")
    ResponseEntity<?> patterns(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "variable", required = false) String variable,
                               @RequestParam(name = "kind", required = false) String kind,
                               @RequestParam(name = "from", required = false) String from,
                               @RequestParam(name = "to", required = false) String to,
                               @RequestParam(name = "granularity", required = false) String granularity, HttpServletRequest request) {
        ReportingAccess.Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_RANGE);
        List<FieldIssue> issues = new ArrayList<>(range.issues());
        PatternService.Kind k = kind == null ? null : PatternService.wireKinds().get(kind);
        if (k == null) {
            issues.add(new FieldIssue("kind", "El tipo debe ser hourly_profile, day_hour, weekday o week."));
        }
        EnabledVariable v = variable == null ? null : spaces.enabledVariables(spaceId).get(variable);
        if (v == null) {
            issues.add(new FieldIssue("variable", "La variable no está habilitada en este espacio."));
        }
        Ranges.Granularity g = Ranges.granularity(granularity, issues);
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        if (caller.user() && k != PatternService.Kind.HOURLY_PROFILE) {
            return access.status(request, 403);
        }
        PatternService.Pattern p = service.pattern(spaceId, v, spaces.timezone(spaceId), k, range.from(), range.to(), g);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("space_id", spaceId);
        body.put("variable", variable);
        body.put("kind", kind);
        body.put("granularity", p.granularity().wire());
        body.put("days_with_data", p.daysWithData());
        body.put("min_days", p.minDays());
        body.put("sufficient", p.sufficient());
        body.put("cells", p.cells().stream().map(PatternController::cell).toList());
        return ResponseEntity.ok(body);
    }

    private static Map<String, Object> cell(PatternService.Cell c) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (c.weekday() != null) {
            m.put("weekday", c.weekday());
        }
        if (c.hour() != null) {
            m.put("hour", c.hour());
        }
        if (c.weekStart() != null) {
            m.put("week_start", c.weekStart());
        }
        m.put("p10", c.p10());
        m.put("p50", c.p50());
        m.put("p90", c.p90());
        m.put("n", c.n());
        return m;
    }
}
