package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Rutas de indicadores (RF-15, FE-46, DLT-036): valores diarios por espacio, definiciones visibles del catálogo y comparación entre
 * espacios del alcance. Una persona usuaria solo ve los indicadores de su audiencia; la comparación es del personal.
 */
@RestController
class IndicatorController {

    private static final Duration DEFAULT_RANGE = Duration.ofDays(7);
    private static final Duration MAX_RANGE = Duration.ofDays(366);
    private static final Duration MAX_COMPARISON = Duration.ofDays(92);
    private static final int MAX_SPACES = 50;

    private final ReportingAccess access;
    private final IndicatorService service;
    private final JdbcClient jdbc;
    private final Clock clock;

    IndicatorController(ReportingAccess access, IndicatorService service, JdbcClient jdbc, Clock clock) {
        this.access = access;
        this.service = service;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/api/v1/indicator-definitions")
    ResponseEntity<?> definitions(HttpServletRequest request) {
        ReportingAccess.Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, ReportingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<Map<String, Object>> out = IndicatorCatalog.all().stream().filter(d -> d.visibleTo(caller.role()))
                .map(IndicatorController::definition).toList();
        return ResponseEntity.ok(out);
    }

    @GetMapping("/api/v1/spaces/{space_id}/indicators")
    ResponseEntity<?> indicators(@PathVariable("space_id") UUID spaceId,
                                 @RequestParam(name = "indicator_code", required = false) String code,
                                 @RequestParam(name = "from", required = false) String from,
                                 @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        ReportingAccess.Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_RANGE);
        List<FieldIssue> issues = new ArrayList<>(range.issues());
        List<String> codes = IndicatorCatalog.dailyCodes().stream()
                .filter(c -> IndicatorCatalog.find(c).orElseThrow().visibleTo(caller.role())).toList();
        if (code != null) {
            Optional<IndicatorCatalog.Definition> def = IndicatorCatalog.find(code);
            if (def.isEmpty() || !def.get().visibleTo(caller.role())) {
                issues.add(new FieldIssue("indicator_code", "El indicador no existe en el catálogo."));
            }
            codes = codes.contains(code) ? List.of(code) : List.of();
        }
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        return ResponseEntity.ok(service.daily(spaceId, range.from(), range.to(), codes).stream().map(IndicatorController::value).toList());
    }

    @GetMapping("/api/v1/indicator-comparison")
    ResponseEntity<?> comparison(@RequestParam(name = "indicator_code", required = false) String code,
                                 @RequestParam(name = "space_ids", required = false) String spaceIds,
                                 @RequestParam(name = "from", required = false) String from,
                                 @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_COMPARISON);
        List<FieldIssue> issues = new ArrayList<>(range.issues());
        Optional<IndicatorCatalog.Definition> def = code == null ? Optional.empty() : IndicatorCatalog.find(code);
        if (def.isEmpty() || def.get().kind() != IndicatorCatalog.Kind.DAILY) {
            issues.add(new FieldIssue("indicator_code", "Elige un indicador diario del catálogo."));
        }
        Set<UUID> requested = parseIds(spaceIds, issues);
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        List<UUID> scope = access.staffScope().stream().filter(id -> requested.isEmpty() || requested.contains(id)).toList();
        List<Map<String, Object>> spaces = new ArrayList<>();
        for (UUID id : scope) {
            List<IndicatorService.DayValue> days = service.daily(id, range.from(), range.to(), List.of(code));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("space_id", id);
            row.put("space_name", jdbc.sql("SELECT name FROM space WHERE space_id = ?").param(id).query(String.class).single());
            row.put("value", IndicatorService.summarize(def.get().rangeOp(), days));
            row.put("days", days.stream().map(IndicatorController::value).toList());
            spaces.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("indicator_code", code);
        body.put("from", range.from());
        body.put("to", range.to());
        body.put("spaces", spaces);
        return ResponseEntity.ok(body);
    }

    private static Set<UUID> parseIds(String text, List<FieldIssue> issues) {
        Set<UUID> out = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        try {
            for (String part : text.split(",")) {
                out.add(UUID.fromString(part.trim()));
            }
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("space_ids", "Usa identificadores de espacio separados por comas."));
        }
        if (out.size() > MAX_SPACES) {
            issues.add(new FieldIssue("space_ids", "Compara como máximo 50 espacios."));
        }
        return out;
    }

    static Map<String, Object> value(IndicatorService.DayValue v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("indicator_code", v.code());
        m.put("day", v.day());
        m.put("value", v.value());
        m.put("completeness", v.completeness());
        return m;
    }

    private static Map<String, Object> definition(IndicatorCatalog.Definition d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("indicator_code", d.code());
        m.put("name", d.name());
        m.put("source", d.source());
        m.put("operation", d.operation());
        m.put("granularity", d.granularity());
        m.put("chart", d.chart());
        m.put("decision", d.decision());
        m.put("unit", d.unit());
        m.put("audience", d.audience());
        m.put("provisional", d.provisional());
        m.put("available", d.available());
        return m;
    }
}
