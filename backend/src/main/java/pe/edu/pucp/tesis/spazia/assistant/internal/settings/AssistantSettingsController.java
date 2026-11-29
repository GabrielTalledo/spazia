package pe.edu.pucp.tesis.spazia.assistant.internal.settings;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelGateway;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.identity.api.query.FeatureSwitchWriter;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** Cuota propia, configuración de la IA y tope por espacio (FE-84, FE-85, SPEC-019 R6, R8, R9, R16). */
@RestController
@RequestMapping("/api/v1")
class AssistantSettingsController {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final BigDecimal MAX_CAP = new BigDecimal("50");

    private final AiSettingsStore store;
    private final ModelGateway gateway;
    private final FeatureSwitches switches;
    private final FeatureSwitchWriter writer;
    private final SpaceAccessPolicy policy;
    private final SessionAssurance assurance;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final JdbcClient jdbc;
    private final Clock clock;

    AssistantSettingsController(AiSettingsStore store, ModelGateway gateway, FeatureSwitches switches, FeatureSwitchWriter writer,
            SpaceAccessPolicy policy, SessionAssurance assurance, ProblemFactory problems, ApplicationEventPublisher events,
            JdbcClient jdbc, Clock clock) {
        this.store = store;
        this.gateway = gateway;
        this.switches = switches;
        this.writer = writer;
        this.policy = policy;
        this.assurance = assurance;
        this.problems = problems;
        this.events = events;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/assistant/quota")
    ResponseEntity<?> quota(@RequestParam(name = "space_id", required = false) UUID space, Authentication auth,
            HttpServletRequest request) {
        String role = has(auth, "admin") ? "admin" : has(auth, "operator") ? "operator" : "user";
        SpaceAccessPolicy.Decision decision = space == null ? SpaceAccessPolicy.Decision.ALLOWED
                : policy.check(space, Set.of("user", "operator", "admin"));
        if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
            // Visible fuera del ámbito → 403; invisible → 404 (DLT-037).
            return problems.response(request, decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
        }
        UUID user = ((Actor) auth.getPrincipal()).userId();
        AiSettingsStore.AiSettings s = store.get();
        LocalDate day = LocalDate.now(clock.withZone(LIMA));
        BigDecimal[] daily = used(user, "day", day);
        int limit = s.dailyQuestions(role);
        int used = daily[0].intValue();
        // Sin preguntas restantes tampoco se puede preguntar (R6, CP-33): mismo código que el 429 del envío.
        String reason = !switches.isEnabled(FeatureSwitch.AI_ASSISTANT) ? "ai_disabled"
                : !gateway.available() ? "provider_unavailable"
                : used < limit ? null : role.equals("user") ? "quota_exhausted" : "budget_exhausted";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", reason == null ? "ai" : "no_ai");
        out.put("reason", reason);
        out.put("role", role);
        out.put("questions_limit", Math.max(1, limit));
        out.put("questions_used", used);
        out.put("questions_remaining", Math.max(0, limit - used));
        out.put("resets_at", day.plusDays(1).atStartOfDay(LIMA).toInstant().toString());
        boolean staff = !role.equals("user");
        BigDecimal[] monthly = used(user, "month", day.withDayOfMonth(1));
        out.put("daily_budget_usd", !staff ? null : role.equals("admin") ? s.adminDailyBudget() : s.operatorDailyBudget());
        out.put("daily_spent_usd", staff ? daily[1] : null);
        out.put("monthly_budget_usd", !staff ? null : role.equals("admin") ? s.adminMonthlyBudget() : s.operatorMonthlyBudget());
        out.put("monthly_spent_usd", staff ? monthly[1] : null);
        out.put("space_cap_used_pct", staff && space != null ? budget(space, YearMonth.from(day)).get("used_pct") : null);
        return ResponseEntity.ok(out);
    }

    private BigDecimal[] used(UUID user, String period, LocalDate start) {
        return jdbc.sql("SELECT questions, committed_usd FROM ai_user_quota WHERE app_user_id = ? AND period = ? AND period_start = ?")
                .params(user, period, Date.valueOf(start))
                .query((rs, i) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2)})
                .optional().orElse(new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
    }

    @GetMapping("/assistant/settings")
    ResponseEntity<?> get(Authentication auth, HttpServletRequest request) {
        return has(auth, "admin") ? ResponseEntity.ok(view(store.get())) : problems.response(request, 403, null);
    }

    @PutMapping("/assistant/settings")
    ResponseEntity<?> put(@RequestBody Map<String, Object> body, Authentication auth, HttpServletRequest request) {
        if (!has(auth, "admin")) {
            return problems.response(request, 403, null);
        }
        if (!totpRecent(request)) {
            return problems.response(request, 403, "totp_required", null);
        }
        AiSettingsStore.AiSettings old = store.get();
        AiSettingsStore.AiSettings next;
        boolean enabled;
        try {
            enabled = (Boolean) java.util.Objects.requireNonNull(body.get("enabled"));
            Map<?, ?> q = (Map<?, ?>) body.get("daily_questions");
            Map<?, ?> roles = body.get("role_budgets_usd") instanceof Map<?, ?> m ? m : Map.of();
            Map<?, ?> op = roles.get("operator") instanceof Map<?, ?> m ? m : Map.of();
            Map<?, ?> admin = roles.get("admin") instanceof Map<?, ?> m ? m : Map.of();
            next = new AiSettingsStore.AiSettings(integer(q.get("user"), null, 3, 10), integer(q.get("operator"), null, 0, 10_000),
                    integer(q.get("admin"), null, 0, 10_000), money(op.get("daily"), old.operatorDailyBudget()),
                    money(op.get("monthly"), old.operatorMonthlyBudget()), money(admin.get("daily"), old.adminDailyBudget()),
                    money(admin.get("monthly"), old.adminMonthlyBudget()), money(body.get("monthly_budget_usd"), null),
                    money(body.get("space_monthly_cap_usd"), old.spaceMonthlyCap()),
                    integer(body.get("alert_threshold_pct"), old.alertThresholdPct(), 1, 100),
                    money(body.get("max_cost_per_question_usd"), null),
                    integer(body.get("max_input_tokens_per_call"), old.maxInputTokens(), 1, 20_000),
                    integer(body.get("max_output_tokens_per_call"), old.maxOutputTokens(), 1, 600),
                    integer(body.get("max_tokens_per_conversation"), old.maxConversationTokens(), 1, 60_000));
        } catch (IllegalArgumentException | ClassCastException | NullPointerException e) {
            return problems.response(request, 400, null);
        }
        UUID actor = ((Actor) auth.getPrincipal()).userId();
        store.save(next, actor, clock.instant());
        if (switches.isEnabled(FeatureSwitch.AI) != enabled) {
            writer.set(FeatureSwitch.AI, enabled, actor);
        }
        events.publishEvent(new AuditRequested("assistant.settings_changed", "ai_settings", null, null, actor,
                Map.of("enabled", enabled)));
        return ResponseEntity.ok(view(store.get()));
    }

    private Map<String, Object> view(AiSettingsStore.AiSettings s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", switches.isEnabled(FeatureSwitch.AI));
        out.put("daily_questions", Map.of("user", s.userDailyQuestions(), "operator", s.operatorDailyQuestions(),
                "admin", s.adminDailyQuestions()));
        out.put("monthly_budget_usd", s.platformMonthlyBudget());
        out.put("max_cost_per_question_usd", s.maxCostPerQuestion());
        out.put("role_budgets_usd", Map.of("operator", Map.of("daily", s.operatorDailyBudget(), "monthly", s.operatorMonthlyBudget()),
                "admin", Map.of("daily", s.adminDailyBudget(), "monthly", s.adminMonthlyBudget())));
        out.put("space_monthly_cap_usd", s.spaceMonthlyCap());
        out.put("alert_threshold_pct", s.alertThresholdPct());
        out.put("max_input_tokens_per_call", s.maxInputTokens());
        out.put("max_output_tokens_per_call", s.maxOutputTokens());
        out.put("max_tokens_per_conversation", s.maxConversationTokens());
        out.put("provider_status", !gateway.configured() || gateway.circuitOpen() ? "unavailable" : "available");
        return out;
    }

    @GetMapping("/spaces/{space_id}/ai-budget")
    ResponseEntity<?> spaceBudget(@PathVariable("space_id") UUID space, @RequestParam(name = "month", required = false) String month,
            Authentication auth, HttpServletRequest request) {
        ResponseEntity<?> denied = adminOfSpace(space, auth, request);
        if (denied != null) {
            return denied;
        }
        try {
            return ResponseEntity.ok(budget(space, month == null ? YearMonth.now(clock.withZone(LIMA)) : YearMonth.parse(month)));
        } catch (DateTimeParseException e) {
            return problems.response(request, 400, null);
        }
    }

    @PutMapping("/spaces/{space_id}/ai-budget")
    ResponseEntity<?> setSpaceBudget(@PathVariable("space_id") UUID space, @RequestBody Map<String, Object> body, Authentication auth,
            HttpServletRequest request) {
        ResponseEntity<?> denied = adminOfSpace(space, auth, request);
        if (denied != null) {
            return denied;
        }
        BigDecimal cap;
        try {
            cap = body.get("cap_usd") == null ? null : money(body.get("cap_usd"), null);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, null);
        }
        if (!body.containsKey("cap_usd") || cap != null && cap.compareTo(MAX_CAP) > 0) {
            return problems.response(request, 400, null);
        }
        AiSettingsStore.AiSettings s = store.get();
        if (cap != null && cap.compareTo(s.platformMonthlyBudget()) > 0) {
            return problems.response(request, 400, "cap_above_platform_budget", null);
        }
        UUID actor = ((Actor) auth.getPrincipal()).userId();
        Timestamp now = Timestamp.from(clock.instant());
        if (cap == null) {
            jdbc.sql("DELETE FROM ai_space_cap WHERE space_id = ?").param(space).update();
        } else {
            jdbc.sql("""
                            INSERT INTO ai_space_cap (space_id, cap_usd, updated_at, updated_by) VALUES (?, ?, ?, ?)
                            ON CONFLICT (space_id) DO UPDATE SET cap_usd = excluded.cap_usd, updated_at = excluded.updated_at,
                                   updated_by = excluded.updated_by""")
                    .params(space, cap, now, actor).update();
        }
        YearMonth month = YearMonth.now(clock.withZone(LIMA));
        jdbc.sql("UPDATE ai_space_budget SET cap_usd = ?, updated_at = ? WHERE space_id = ? AND month = ?")
                .params(cap == null ? s.spaceMonthlyCap() : cap, now, space, Date.valueOf(month.atDay(1))).update();
        events.publishEvent(new AuditRequested("assistant.space_cap_changed", "space", space, space, actor,
                Map.of("cap_usd", cap == null ? "default" : cap.toPlainString())));
        return ResponseEntity.ok(budget(space, month));
    }

    private Map<String, Object> budget(UUID space, YearMonth month) {
        AiSettingsStore.AiSettings s = store.get();
        BigDecimal override = jdbc.sql("SELECT cap_usd FROM ai_space_cap WHERE space_id = ?").param(space)
                .query(BigDecimal.class).optional().orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("space_id", space.toString());
        out.put("month", month.toString());
        out.put("cap_usd", override == null ? s.spaceMonthlyCap() : override);
        out.put("default_cap_usd", s.spaceMonthlyCap());
        out.put("overridden", override != null);
        out.put("committed_usd", BigDecimal.ZERO);
        out.put("reserved_usd", BigDecimal.ZERO);
        out.put("alerted_at", null);
        jdbc.sql("SELECT cap_usd, committed_usd, reserved_usd, alerted_at FROM ai_space_budget WHERE space_id = ? AND month = ?")
                .params(space, Date.valueOf(month.atDay(1)))
                .query(rs -> {
                    out.put("cap_usd", rs.getBigDecimal(1));
                    out.put("committed_usd", rs.getBigDecimal(2));
                    out.put("reserved_usd", rs.getBigDecimal(3));
                    out.put("alerted_at", rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant().toString());
                });
        BigDecimal cap = (BigDecimal) out.get("cap_usd");
        out.put("used_pct", cap.signum() == 0 ? BigDecimal.ZERO
                : ((BigDecimal) out.get("committed_usd")).multiply(BigDecimal.valueOf(100)).divide(cap, 2, RoundingMode.HALF_UP));
        out.put("alert_threshold_pct", s.alertThresholdPct());
        return out;
    }

    private ResponseEntity<?> adminOfSpace(UUID space, Authentication auth, HttpServletRequest request) {
        if (!has(auth, "admin")) {
            return problems.response(request, 403, null);
        }
        return policy.check(space, Set.of("admin")) == SpaceAccessPolicy.Decision.ALLOWED ? null
                : problems.response(request, 404, null);
    }

    private static int integer(Object value, Integer fallback, int min, int max) {
        if (value == null && fallback != null) {
            return fallback;
        }
        if (!(value instanceof Integer i) || i < min || i > max) {
            throw new IllegalArgumentException("fuera de rango");
        }
        return i;
    }

    private static BigDecimal money(Object value, BigDecimal fallback) {
        if (value == null && fallback != null) {
            return fallback;
        }
        if (!(value instanceof Number n) || n.doubleValue() < 0 || n.doubleValue() > 100) {
            throw new IllegalArgumentException("fuera de rango");
        }
        return new BigDecimal(n.toString());
    }

    private boolean totpRecent(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies != null && Arrays.stream(cookies).filter(c -> SessionResolver.COOKIE.equals(c.getName())).findFirst()
                .map(c -> assurance.totpRecent(c.getValue())).orElse(false);
    }

    private static boolean has(Authentication auth, String role) {
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_" + role));
    }
}
