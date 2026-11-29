package pe.edu.pucp.tesis.spazia.occupancy.internal.comparison;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** Ruta {@code getModelComparison} (SPEC-028 R8, FE-71): compara versiones del modelo sobre campañas de validación; solo {@code admin}. */
@RestController
class ModelComparisonController {

    private static final int MAX_CAMPAIGNS = 20;

    private final ModelComparison comparison;
    private final ProblemFactory problems;

    ModelComparisonController(ModelComparison comparison, ProblemFactory problems) {
        this.comparison = comparison;
        this.problems = problems;
    }

    @GetMapping("/api/v1/validation/model-comparison")
    ResponseEntity<?> compare(@RequestParam(name = "campaign_id", required = false) List<String> campaignIds,
                              @RequestParam(name = "tolerance", required = false) String tolerance, HttpServletRequest request) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Actor actor)) {
            return problems.response(request, 401, null);
        }
        if (!"admin".equals(actor.role())) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Set<UUID> ids = ids(campaignIds, issues);
        int allowed = tolerance(tolerance, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<ModelComparison.Campaign> campaigns = comparison.campaigns(ids);
        if (campaigns.stream().map(ModelComparison.Campaign::campaignId).distinct().count() < ids.size()) {
            return problems.response(request, 404, null);
        }
        ModelComparison.Result result = ModelComparison.evaluate(campaigns, allowed);
        if (result.rows().isEmpty()) {
            return problems.response(request, 422,
                    List.of(new FieldIssue("campaign_id", "Las campañas elegidas no tienen muestras con conteo automático y manual.")));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("comparable", result.comparable());
        body.put("tolerance", allowed);
        body.put("confidence", 0.95);
        body.put("rows", result.rows().stream().map(ModelComparisonController::view).toList());
        return ResponseEntity.ok(body);
    }

    private static Set<UUID> ids(List<String> values, List<FieldIssue> issues) {
        Set<UUID> out = new LinkedHashSet<>();
        try {
            for (String value : values == null ? List.<String>of() : values) {
                out.add(UUID.fromString(value));
            }
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("campaign_id", "Hay una campaña con un código inválido."));
            return out;
        }
        if (out.isEmpty() || out.size() > MAX_CAMPAIGNS) {
            issues.add(new FieldIssue("campaign_id", "Elige entre 1 y 20 campañas."));
        }
        return out;
    }

    private static int tolerance(String value, List<FieldIssue> issues) {
        if (value == null) {
            return 1;
        }
        try {
            int n = Integer.parseInt(value);
            if (n >= 0 && n <= 5) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // cae en el mismo aviso
        }
        issues.add(new FieldIssue("tolerance", "La tolerancia va de 0 a 5 personas."));
        return 1;
    }

    private static Map<String, Object> view(ModelComparison.Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model_version", r.modelVersion());
        m.put("campaigns", r.campaigns());
        m.put("sessions", r.sessions());
        m.put("n", r.n());
        m.put("hits", r.hits());
        m.put("accuracy", r.accuracy());
        m.put("ci_low", r.ciLow());
        m.put("ci_high", r.ciHigh());
        m.put("mae", r.mae());
        m.put("coverage", r.coverage());
        return m;
    }
}
