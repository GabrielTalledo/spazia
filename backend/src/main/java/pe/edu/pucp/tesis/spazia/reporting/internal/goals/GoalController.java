package pe.edu.pucp.tesis.spazia.reporting.internal.goals;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorCatalog;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.ReportingAccess;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Rutas de metas por indicador (FE-86, DLT-036): el personal del alcance las consulta con su semáforo, las fija y las retira; cada
 * cambio queda en la auditoría (INV-05) mediante el evento compartido, porque {@code reporting} no depende de {@code audit}.
 */
@RestController
class GoalController {

    private static final Set<String> FIELDS = Set.of("direction", "warn_value", "alert_value");
    private static final Set<String> DIRECTIONS = Set.of("higher_is_better", "lower_is_better");

    private final ReportingAccess access;
    private final GoalService service;
    private final ApplicationEventPublisher events;

    GoalController(ReportingAccess access, GoalService service, ApplicationEventPublisher events) {
        this.access = access;
        this.service = service;
        this.events = events;
    }

    @GetMapping("/api/v1/spaces/{space_id}/indicator-goals")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        return denied.orElseGet(() -> ResponseEntity.ok(service.list(spaceId).stream().map(GoalController::view).toList()));
    }

    @PutMapping("/api/v1/spaces/{space_id}/indicator-goals/{indicator_code}")
    ResponseEntity<?> put(@PathVariable("space_id") UUID spaceId, @PathVariable("indicator_code") String code,
                          @RequestBody(required = false) Map<String, Object> body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<IndicatorCatalog.Definition> def = IndicatorCatalog.find(code);
        if (def.isEmpty()) {
            return access.status(request, 404);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Object direction = body == null ? null : body.get("direction");
        Double warn = number(body, "warn_value", issues);
        Double alert = number(body, "alert_value", issues);
        if (!(direction instanceof String d) || !DIRECTIONS.contains(d)) {
            issues.add(new FieldIssue("direction", "El sentido debe ser higher_is_better o lower_is_better."));
        }
        if (body != null) {
            body.keySet().stream().filter(k -> !FIELDS.contains(k)).forEach(k -> issues.add(new FieldIssue(k, "Campo no admitido.")));
        }
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        if (def.get().kind() != IndicatorCatalog.Kind.DAILY) {
            return access.unprocessable(request, "Solo los indicadores diarios admiten meta.",
                    List.of(new FieldIssue("indicator_code", "Este indicador no tiene un valor diario que comparar.")));
        }
        if (!GoalService.ordered((String) direction, warn, alert)) {
            return access.unprocessable(request, "El umbral de alerta debe ser más exigente que el de aviso según el sentido de la meta.",
                    List.of(new FieldIssue("alert_value", "Con este sentido, la alerta no puede quedar del lado bueno del aviso.")));
        }
        GoalService.Status status = service.upsert(spaceId, code, (String) direction, warn, alert);
        audit("indicator_goal.updated", spaceId, Map.of("indicator_code", code, "direction", direction, "warn_value", warn,
                "alert_value", alert));
        return ResponseEntity.ok(view(status));
    }

    @DeleteMapping("/api/v1/spaces/{space_id}/indicator-goals/{indicator_code}")
    ResponseEntity<?> delete(@PathVariable("space_id") UUID spaceId, @PathVariable("indicator_code") String code,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (!service.delete(spaceId, code)) {
            return access.status(request, 404);
        }
        audit("indicator_goal.deleted", spaceId, Map.of("indicator_code", code));
        return ResponseEntity.noContent().build();
    }

    private void audit(String action, UUID spaceId, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, "indicator_goal", spaceId, spaceId, access.caller().userId(), detail));
    }

    private static Double number(Map<String, Object> body, String field, List<FieldIssue> issues) {
        Object v = body == null ? null : body.get(field);
        if (v instanceof Number n && Double.isFinite(n.doubleValue())) {
            return n.doubleValue();
        }
        issues.add(new FieldIssue(field, "Indica un número."));
        return null;
    }

    private static Map<String, Object> view(GoalService.Status s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("indicator_code", s.goal().code());
        m.put("direction", s.goal().direction());
        m.put("warn_value", s.goal().warn());
        m.put("alert_value", s.goal().alert());
        m.put("value", s.value());
        m.put("value_day", s.valueDay());
        m.put("light", s.light());
        m.put("updated_at", s.goal().updatedAt());
        return m;
    }
}
