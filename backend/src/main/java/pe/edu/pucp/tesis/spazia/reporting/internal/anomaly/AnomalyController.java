package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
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
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies.Anomaly;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies.Rule;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/** Ruta {@code listSpaceAnomalies} (SPEC-028 R1 a R3): {@code operator} en sus espacios y {@code admin} en todos (DLT-037). */
@RestController
class AnomalyController {

    private static final int MAX_RANGE_DAYS = 400;

    private final ReportingAccess access;
    private final AnomalyService service;
    private final SpaceDirectory spaces;

    AnomalyController(ReportingAccess access, AnomalyService service, SpaceDirectory spaces) {
        this.access = access;
        this.service = service;
        this.spaces = spaces;
    }

    @GetMapping("/api/v1/spaces/{space_id}/anomalies")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "variable", required = false) String variable,
                           @RequestParam(name = "from", required = false) String from,
                           @RequestParam(name = "to", required = false) String to,
                           @RequestParam(name = "rule", required = false) String rule,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) String limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        Map<String, EnabledVariable> variables = spaces.enabledVariables(spaceId);
        if (variable == null || !variables.containsKey(variable)) {
            issues.add(new FieldIssue("variable", "Elige una variable habilitada en este espacio."));
        }
        LocalDate first = date(from, "from", issues);
        LocalDate last = date(to, "to", issues);
        if (first != null && last != null && (first.isAfter(last) || first.plusDays(MAX_RANGE_DAYS).isBefore(last))) {
            issues.add(new FieldIssue("from", "El rango de fechas debe ir en orden y abarcar 400 días como máximo."));
        }
        Rule wanted = rule(rule, issues);
        int size = size(limit, issues);
        Cursor after = null;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("cursor", "El cursor no es válido."));
        }
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        List<AnomalyStore.Row> all = service.rows(spaceId, variable, first, last, wanted);
        Cursor mark = after;
        List<AnomalyStore.Row> rest = mark == null ? all : all.stream().filter(r -> follows(r, mark)).toList();
        List<AnomalyStore.Row> page = rest.stream().limit(size).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", service.describe(spaceId, page).stream().map(AnomalyController::view).toList());
        body.put("next_cursor", rest.size() > page.size()
                ? new Cursor(page.getLast().episode().start(), page.getLast().anomalyId()).encode() : null);
        body.put("total", all.size());
        return ResponseEntity.ok(body);
    }

    /** Mismo orden que la lista: inicio y luego identificador, ambos descendentes. */
    private static boolean follows(AnomalyStore.Row r, Cursor mark) {
        int byStart = r.episode().start().compareTo(mark.ts());
        return byStart < 0 || byStart == 0 && r.anomalyId().compareTo(mark.id()) < 0;
    }

    private static Map<String, Object> view(Anomaly a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("anomaly_id", a.anomalyId());
        m.put("space_id", a.spaceId());
        m.put("variable", a.variable());
        m.put("unit", a.unit());
        m.put("rule", a.rule().code());
        m.put("rule_label", a.ruleLabel());
        m.put("started_at", a.startedAt().toString());
        m.put("ended_at", a.endedAt().toString());
        m.put("minutes", a.minutes());
        m.put("observed", a.observed());
        m.put("reference", a.reference());
        m.put("threshold", a.threshold());
        m.put("explanation", a.explanation());
        return m;
    }

    private static LocalDate date(String text, String field, List<FieldIssue> issues) {
        try {
            return text == null ? null : LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "Usa una fecha con el formato AAAA-MM-DD."));
            return null;
        }
    }

    private static Rule rule(String code, List<FieldIssue> issues) {
        if (code == null) {
            return null;
        }
        for (Rule r : Rule.values()) {
            if (r.code().equals(code)) {
                return r;
            }
        }
        issues.add(new FieldIssue("rule", "La regla no existe."));
        return null;
    }

    private static int size(String limit, List<FieldIssue> issues) {
        if (limit == null) {
            return 50;
        }
        try {
            int n = Integer.parseInt(limit);
            if (n >= 1 && n <= 100) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // cae en el mismo aviso
        }
        issues.add(new FieldIssue("limit", "El tamaño de página va de 1 a 100."));
        return 50;
    }
}
