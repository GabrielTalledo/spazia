package pe.edu.pucp.tesis.spazia.alerting.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.FixedWindowLimit;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;
import tools.jackson.databind.JsonNode;

/**
 * Prueba de una regla con los últimos 7 días de telemetría guardada (CAMBIO-019, RF-12): operador y administrador, 10 por minuto y
 * persona porque recorre la semana completa. Solo lee: no guarda la regla, no abre alertas ni avisa a nadie.
 */
@RestController
class SimulationController {

    static final Duration PERIOD = Duration.ofDays(7);
    static final int PER_MINUTE = 10;

    private final RuleStore store;
    private final AlertAccess access;
    private final ReadingsView readings;
    private final FixedWindowLimit limit;
    private final ProblemFactory problems;
    private final Clock clock;

    SimulationController(RuleStore store, AlertAccess access, ReadingsView readings, FixedWindowLimit limit, ProblemFactory problems,
                         Clock clock) {
        this.store = store;
        this.access = access;
        this.readings = readings;
        this.limit = limit;
        this.problems = problems;
        this.clock = clock;
    }

    @PostMapping("/api/v1/spaces/{space_id}/alert-rules/simulate")
    ResponseEntity<?> simulate(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode b, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        // El alcance command_user es el de las acciones costosas por persona; el prefijo separa su cubo.
        OptionalLong wait = limit.take("command_user", "alert_simulation:" + access.actorId(), PER_MINUTE, Duration.ofMinutes(1));
        if (wait.isPresent()) {
            return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(wait.getAsLong()))
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problems.build(request, 429, "rate_limited", null));
        }
        AlertRule rule = RuleController.merge(UUID.randomUUID(), spaceId, b, null);
        boolean variableEnabled = rule.variableCode() != null && store.enabledVariableId(spaceId, rule.variableCode()).isPresent();
        List<FieldIssue> issues = RuleValidator.rule(rule, variableEnabled);
        if (!issues.isEmpty()) {
            return access.badRequest(request, issues);
        }
        Instant to = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant from = to.minus(PERIOD);
        if (!rule.isVariable() || combinesOccupancy(spaceId, b)) {
            return ResponseEntity.ok(view(from, to, new RuleSimulator.Result(0, 0, 0, List.of()), "source_not_supported"));
        }
        List<Minute> minutes = readings.minutes(spaceId, rule.variableCode(), from.minus(RuleSignals.lookback(rule)), to);
        RuleSimulator.Result result = RuleSimulator.run(rule, minutes, from, to);
        return ResponseEntity.ok(view(from, to, result, result.sampleCount() == 0 ? "no_data" : null));
    }

    /** La condición combinada con la ocupación vive en la regla guardada (DLT-007) y su historial no se reproduce. */
    private boolean combinesOccupancy(UUID spaceId, JsonNode b) {
        String id = b.path("alert_rule_id").isString() ? b.path("alert_rule_id").asString() : "";
        if (!id.matches("^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$")) {
            return false;
        }
        return store.find(spaceId, UUID.fromString(id)).map(r -> r.occupancyRatio() != null).orElse(false);
    }

    private static Map<String, Object> view(Instant from, Instant to, RuleSimulator.Result r, String unavailable) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", from.toString());
        m.put("to", to.toString());
        m.put("sample_count", r.sampleCount());
        m.put("fired_count", r.firedCount());
        m.put("total_seconds", r.totalSeconds());
        m.put("episodes", r.episodes().stream().map(SimulationController::episode).toList());
        m.put("unavailable_reason", unavailable);
        return m;
    }

    private static Map<String, Object> episode(RuleSimulator.Episode e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opened_at", e.openedAt().toString());
        m.put("closed_at", e.closedAt() == null ? null : e.closedAt().toString());
        m.put("duration_seconds", e.durationSeconds());
        m.put("peak_value", e.peakValue());
        return m;
    }
}
