package pe.edu.pucp.tesis.spazia.reporting.internal.analysis;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisThresholdService.Change;
import pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisThresholdService.Criterion;
import pe.edu.pucp.tesis.spazia.reporting.internal.analysis.AnalysisThresholdService.Threshold;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/** Análisis de un espacio y sus umbrales (CAMBIO-022): solo personal del alcance; los cambios quedan en la auditoría. */
@RestController
class SpaceAnalysisController {

    private static final int DEFAULT_DAYS = 7;
    private static final int MAX_DAYS = 31;

    private final ReportingAccess access;
    private final SpaceAnalysisService service;
    private final AnalysisThresholdService thresholds;
    private final SpaceDirectory spaces;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    SpaceAnalysisController(ReportingAccess access, SpaceAnalysisService service, AnalysisThresholdService thresholds,
                            SpaceDirectory spaces, ApplicationEventPublisher events, Clock clock) {
        this.access = access;
        this.service = service;
        this.thresholds = thresholds;
        this.spaces = spaces;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/analysis")
    ResponseEntity<?> analysis(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                               @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        LocalDate today = LocalDate.ofInstant(clock.instant(), spaces.timezone(spaceId));
        LocalDate first = date("from", from, issues);
        LocalDate last = date("to", to, issues);
        if (last == null) {
            last = first == null || first.plusDays(DEFAULT_DAYS - 1).isAfter(today) ? today : first.plusDays(DEFAULT_DAYS - 1);
        }
        if (first == null) {
            first = last.minusDays(DEFAULT_DAYS - 1);
        }
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        if (first.isAfter(last)) {
            return rejected(request, new FieldIssue("from", "El primer día no puede ser posterior al último."));
        }
        if (ChronoUnit.DAYS.between(first, last) >= MAX_DAYS) {
            return rejected(request, new FieldIssue("to", "El periodo no puede superar 31 días."));
        }
        SpaceAnalysisService.Analysis a = service.analyze(spaceId, first, last);
        return ResponseEntity.ok(map("space_id", spaceId, "from", first, "to", last, "timezone", a.zone().getId(),
                "enclosure", a.enclosure(), "capacity", a.capacity(),
                "variables", list(a.variables(), v -> map("code", v.code(), "unit", v.unit())),
                "thresholds", list(a.thresholds(), SpaceAnalysisController::threshold),
                "calendar", list(a.calendar(), c -> map("date", c.date(), "open_hours", c.openHours())),
                "series", list(a.series(), s -> map("variable", s.variable(), "points", list(s.points(),
                        p -> map("ts", p.ts(), "mean", p.mean(), "min", p.min(), "max", p.max(), "minutes", p.minutes())))),
                "days", list(a.days(), d -> map("date", d.date(), "variable", d.variable(), "minutes", d.minutes(),
                        "covered_minutes", d.covered(), "expected_minutes", d.expected(), "min", d.min(), "min_at", d.minAt(),
                        "max", d.max(), "max_at", d.maxAt(), "mean", d.mean(), "minutes_above", d.minutesAbove(),
                        "longest_run_minutes", d.longestRun(), "category_changes", d.categoryChanges(), "jumps", d.jumps(),
                        "dose_sed", d.doseSed(),
                        "categories", list(d.categories(), c -> map("level", c.level(), "minutes", c.minutes())))),
                "episodes", list(a.episodes(), e -> map("kind", e.kind(), "starts_at", e.startsAt(), "ends_at", e.endsAt(),
                        "minutes", e.minutes(), "peak", e.peak(), "peak_at", e.peakAt(), "people_max", e.peopleMax())),
                "occupancy_conditions", list(a.occupancyConditions(), c -> map("kind", c.kind(),
                        "occupied_minutes", c.occupiedMinutes(), "high_minutes", c.highMinutes(),
                        "people_mean", c.peopleMean(), "people_max", c.peopleMax()))));
    }

    @GetMapping("/api/v1/spaces/{space_id}/analysis-thresholds")
    ResponseEntity<?> read(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        return denied.isPresent() ? denied.get() : ResponseEntity.ok(view(spaceId));
    }

    @PutMapping("/api/v1/spaces/{space_id}/analysis-thresholds")
    ResponseEntity<?> write(@PathVariable("space_id") UUID spaceId, @RequestBody(required = false) Map<String, Object> body,
                            HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        List<FieldIssue> rejected = new ArrayList<>();
        List<Change> changes = changes(body, issues, rejected);
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        thresholds.withoutRule(spaceId, changes).forEach(c -> rejected.add(
                new FieldIssue(c.key, "El espacio no tiene una regla de alerta activa «por encima» para este criterio.")));
        if (!rejected.isEmpty()) {
            return rejected(request, rejected.toArray(FieldIssue[]::new));
        }
        thresholds.save(spaceId, changes);
        Map<String, Object> detail = new LinkedHashMap<>();
        changes.forEach(c -> detail.put(c.criterion().key, c.value() == null ? c.source() : c.source() + " " + c.value()));
        events.publishEvent(new AuditRequested("analysis_threshold.updated", "analysis_threshold", spaceId, spaceId,
                access.caller().userId(), detail));
        return ResponseEntity.ok(view(spaceId));
    }

    private ResponseEntity<?> rejected(HttpServletRequest request, FieldIssue... issues) {
        return access.unprocessable(request, issues[0].message(), List.of(issues));
    }

    /** {@code issues} reúne los errores de forma (400) y {@code rejected} los valores fuera de rango (422). */
    private static List<Change> changes(Map<String, Object> body, List<FieldIssue> issues, List<FieldIssue> rejected) {
        List<Change> out = new ArrayList<>();
        if (body == null || !(body.get("items") instanceof List<?> items) || items.isEmpty() || body.size() != 1) {
            issues.add(new FieldIssue("items", "Indica al menos un criterio en items."));
            return out;
        }
        Set<Criterion> seen = new HashSet<>();
        for (Object item : items) {
            Map<?, ?> m = item instanceof Map<?, ?> x ? x : Map.of();
            Criterion c = Criterion.of(m.get("key"));
            Object source = m.get("source");
            Double value = m.get("value") instanceof Number n && Double.isFinite(n.doubleValue()) ? n.doubleValue() : null;
            if (c == null || !seen.add(c)) {
                issues.add(new FieldIssue("key", "El criterio no existe o está repetido."));
            } else if (!AnalysisThresholdService.REFERENCE.equals(source) && !AnalysisThresholdService.ALERT_RULE.equals(source)
                    && !AnalysisThresholdService.CUSTOM.equals(source)) {
                issues.add(new FieldIssue(c.key, "El origen debe ser reference, alert_rule o custom."));
            } else if (AnalysisThresholdService.CUSTOM.equals(source) && (value == null || value < c.min || value > c.max)) {
                rejected.add(new FieldIssue(c.key, "Indica un valor entre %s y %s.".formatted(number(c.min), number(c.max))));
            } else {
                out.add(new Change(c, (String) source, AnalysisThresholdService.CUSTOM.equals(source) ? value : null));
            }
        }
        return out;
    }

    private static String number(double v) {
        return (v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v)).replace('.', ',');
    }

    private Map<String, Object> view(UUID spaceId) {
        return map("items", list(List.copyOf(thresholds.thresholds(spaceId).values()), SpaceAnalysisController::threshold));
    }

    private static Map<String, Object> threshold(Threshold t) {
        return map("key", t.criterion().key, "value", t.value(), "source", t.source(), "reference_value", t.criterion().reference,
                "alert_rule_value", t.alertRuleValue());
    }

    private static LocalDate date(String field, String value, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "La fecha debe tener el formato AAAA-MM-DD."));
            return null;
        }
    }

    private static <T> List<Object> list(List<T> items, Function<T, Map<String, Object>> view) {
        return items.stream().<Object>map(view::apply).toList();
    }

    /** Objeto JSON en el orden dado, con los nulos explícitos. */
    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((String) pairs[i], pairs[i + 1]);
        }
        return m;
    }
}
