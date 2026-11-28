package pe.edu.pucp.tesis.spazia.assistant.internal.guided;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.Prefilter;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolCatalog;
import pe.edu.pucp.tesis.spazia.assistant.internal.tools.ToolExecutor;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** Consultas guiadas: las mismas herramientas autorizadas, sin modelo ni cuota (FE-84, INV-09, SPEC-019 R9). */
@RestController
@RequestMapping("/api/v1/assistant/guided-queries")
class GuidedQueryController {

    private record Guided(String key, String tool, String label, String description, boolean chartable) {
    }

    private static final List<Guided> QUERIES = List.of(
            new Guided("current_conditions", "get_current_conditions", "Condiciones actuales", "Cómo está el espacio ahora.", false),
            new Guided("recommendations", "get_recommendations", "Recomendaciones", "Recomendaciones vigentes del espacio.", false),
            new Guided("availability", "get_availability", "Disponibilidad", "Franjas libres y ocupadas de un día.", false),
            new Guided("my_reservations", "list_my_reservations", "Mis reservas", "Tus reservas en un rango de fechas.", false),
            new Guided("best_time_window", "best_time_window", "Mejor hora", "La mejor franja para ir en un día.", false),
            new Guided("peak_hours", "peak_hours", "Horas concurridas", "Cuándo suele haber más gente.", true),
            new Guided("events_and_closures", "list_events_and_closures", "Eventos y cierres", "Lo programado en el espacio.", false),
            new Guided("summarize_variable", "summarize_variable", "Resumen de una variable", "Promedio de un periodo.", false),
            new Guided("hourly_profile", "hourly_profile", "Perfil por hora", "Comportamiento promedio por hora.", true),
            new Guided("compare_periods", "compare_periods", "Comparar periodos", "Frente al periodo anterior.", false),
            new Guided("list_alerts", "list_alerts", "Alertas", "Alertas del espacio en un rango.", false),
            new Guided("reservation_stats", "reservation_stats", "Uso de las reservas", "Indicador de reservas del periodo.", false),
            new Guided("data_quality", "data_quality", "Calidad de los datos", "Completitud y antigüedad.", false),
            new Guided("node_status", "node_status", "Estado del equipo", "Estado del equipo del espacio.", false));

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    private final ToolCatalog catalog;
    private final ToolExecutor executor;
    private final Prefilter prefilter;
    private final ProblemFactory problems;
    private final SpaceAccessPolicy policy;
    private final Clock clock;

    GuidedQueryController(ToolCatalog catalog, ToolExecutor executor, Prefilter prefilter, ProblemFactory problems,
            SpaceAccessPolicy policy, Clock clock) {
        this.policy = policy;
        this.catalog = catalog;
        this.executor = executor;
        this.prefilter = prefilter;
        this.problems = problems;
        this.clock = clock;
    }

    @GetMapping
    Map<String, Object> list(Authentication auth) {
        String role = role(auth);
        return Map.of("items", QUERIES.stream().filter(q -> allowed(q, role)).map(this::view).toList());
    }

    @PostMapping("/{key}")
    ResponseEntity<?> run(@PathVariable("key") String key, @RequestBody Map<String, Object> body, Authentication auth,
            HttpServletRequest request) {
        UUID user = ((Actor) auth.getPrincipal()).userId();
        String role = role(auth);
        Guided query = QUERIES.stream().filter(q -> q.key().equals(key) && allowed(q, role)).findFirst().orElse(null);
        if (query == null) {
            return problems.response(request, 404, null);
        }
        if (!prefilter.allow("guided:" + user, 30)) {
            return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, "60").contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(problems.build(request, 429, "rate_limited", null));
        }
        Map<String, Object> input;
        try {
            input = input(query.tool(), body);
        } catch (IllegalArgumentException | DateTimeParseException | ClassCastException e) {
            return problems.response(request, 400, "invalid_params", null);
        }
        // Espacio invisible → 404 sin revelar que existe; visible fuera del ámbito → 403 (DLT-037).
        SpaceAccessPolicy.Decision decision = policy.check(UUID.fromString((String) body.get("space_id")),
                Set.of("user", "operator", "admin"));
        if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
            return problems.response(request, decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
        }
        ToolExecutor.Outcome outcome = executor.execute(new ToolExecutor.Context(user, role, null, null), query.tool(), input);
        if (!outcome.ok()) {
            return switch (outcome.error()) {
                case "unauthorized", "out_of_scope" -> problems.response(request, 403, null);
                case "invalid_input" -> problems.response(request, 400, "invalid_params", null);
                default -> problems.response(request, 500, null);
            };
        }
        Map<String, Object> result = Map.of("result_id", outcome.resultId(), "tool", query.tool(), "data", outcome.data(),
                "generated_at", outcome.at().toString());
        Object chart = null;
        if (query.chartable()) {
            Map<String, Object> wanted = Map.of("result_ids", List.of(outcome.resultId()), "chart_type", "bar");
            ToolExecutor.Outcome rendered = executor.execute(new ToolExecutor.Context(user, role, null, null), "render_chart", wanted);
            chart = rendered.ok() ? rendered.data() : null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("result", result);
        out.put("chart", chart);
        return ResponseEntity.ok(out);
    }

    /** Completa solo las propiedades que el esquema de la herramienta declara; las fechas se interpretan en Lima. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> input(String tool, Map<String, Object> body) {
        Map<String, Object> schema = catalog.byName(tool).orElseThrow().inputSchema();
        var properties = ((Map<String, Object>) schema.get("properties")).keySet();
        String space = UUID.fromString((String) body.get("space_id")).toString();
        LocalDate today = LocalDate.now(clock.withZone(LIMA));
        LocalDate to = date(body.get("to"), today);
        LocalDate from = date(body.get("from"), to.minusDays(7));
        Map<String, Object> input = new LinkedHashMap<>();
        for (String name : properties) {
            Object value = switch (name) {
                case "space_id" -> space;
                case "space_ids" -> List.of(space);
                case "date" -> date(body.get("date"), today).toString();
                case "from" -> from.toString();
                case "to" -> to.toString();
                case "duration_minutes" -> body.getOrDefault("duration_min", 60);
                case "variable" -> body.get("variable");
                case "statistic" -> "mean";
                case "indicator_code" -> "IND-13";
                case "period_a" -> Map.of("from", from.toString(), "to", to.toString());
                case "period_b" -> {
                    long days = ChronoUnit.DAYS.between(from, to) + 1;
                    yield Map.of("from", from.minusDays(days).toString(), "to", from.minusDays(1).toString());
                }
                default -> null;
            };
            if (value != null) {
                input.put(name, value);
            }
        }
        return input;
    }

    private static LocalDate date(Object value, LocalDate fallback) {
        if (value == null) {
            return fallback;
        }
        String text = (String) value;
        Instant at = text.length() == 10 ? null : OffsetDateTime.parse(text).toInstant();
        return at == null ? LocalDate.parse(text) : LocalDate.ofInstant(at, LIMA);
    }

    private boolean allowed(Guided query, String role) {
        return catalog.byName(query.tool()).map(t -> t.roles().contains(role)).orElse(false);
    }

    private Map<String, Object> view(Guided q) {
        List<Map<String, Object>> params = new java.util.ArrayList<>();
        params.add(Map.of("name", "space_id", "required", true));
        Object properties = catalog.byName(q.tool()).orElseThrow().inputSchema().get("properties");
        for (String name : List.of("date", "from", "to", "duration_minutes", "variable")) {
            if (((Map<?, ?>) properties).containsKey(name)) {
                params.add(Map.of("name", name.equals("duration_minutes") ? "duration_min" : name,
                        "required", name.equals("variable")));
            }
        }
        return Map.of("guided_query_key", q.key(), "label", q.label(), "description", q.description(), "params", params,
                "chartable", q.chartable());
    }

    private static String role(Authentication auth) {
        var granted = auth.getAuthorities().stream().map(a -> a.getAuthority()).toList();
        return granted.contains("ROLE_admin") ? "admin" : granted.contains("ROLE_operator") ? "operator" : "user";
    }
}
