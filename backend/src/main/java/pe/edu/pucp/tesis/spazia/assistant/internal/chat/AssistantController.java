package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.assistant.internal.budget.AiBudget;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.Prefilter;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelGateway;
import pe.edu.pucp.tesis.spazia.assistant.internal.settings.AiSettingsStore;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.json.JsonMapper;

/** Conversaciones y flujo SSE de mensajes del asistente (FE-74, SPEC-019 §2.1): cada persona solo ve lo suyo. */
@RestController
@RequestMapping("/api/v1/assistant/conversations")
class AssistantController {

    private static final Set<String> ALL = Set.of("user", "operator", "admin");

    private final ConversationStore store;
    private final ChatLoop loop;
    private final AiBudget budget;
    private final AiSettingsStore settings;
    private final ModelGateway gateway;
    private final FeatureSwitches switches;
    private final Prefilter prefilter;
    private final GuardLog log;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final JsonMapper mapper;
    private final Clock clock;

    AssistantController(ConversationStore store, ChatLoop loop, AiBudget budget, AiSettingsStore settings, ModelGateway gateway,
            FeatureSwitches switches, Prefilter prefilter, GuardLog log, SpaceAccessPolicy policy, ProblemFactory problems,
            ApplicationEventPublisher events, JsonMapper mapper, Clock clock) {
        this.store = store;
        this.loop = loop;
        this.budget = budget;
        this.settings = settings;
        this.gateway = gateway;
        this.switches = switches;
        this.prefilter = prefilter;
        this.log = log;
        this.policy = policy;
        this.problems = problems;
        this.events = events;
        this.mapper = mapper;
        this.clock = clock;
    }

    @PostMapping
    ResponseEntity<?> create(@RequestBody(required = false) Map<String, Object> body, Authentication auth, HttpServletRequest request) {
        UUID space;
        try {
            space = body == null || body.get("space_id") == null ? null : UUID.fromString((String) body.get("space_id"));
        } catch (IllegalArgumentException | ClassCastException e) {
            return problems.response(request, 400, null);
        }
        if (space != null && policy.check(space, ALL) != SpaceAccessPolicy.Decision.ALLOWED) {
            return outOfScope(request, space);
        }
        String title = body != null && body.get("title") instanceof String t && !t.isBlank()
                ? t.substring(0, Math.min(t.length(), 80)) : "Nueva conversación";
        return ResponseEntity.status(201).body(store.create(user(auth), space, title).view());
    }

    @GetMapping
    ResponseEntity<?> list(@RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", defaultValue = "20") int limit, Authentication auth, HttpServletRequest request) {
        if (limit < 1 || limit > 100) {
            return problems.response(request, 400, null);
        }
        Cursor after = null;
        if (cursor != null) {
            try {
                after = Cursor.decode(cursor);
            } catch (RuntimeException e) {
                return problems.response(request, 400, null);
            }
        }
        List<ConversationStore.Conversation> page = store.list(user(auth), after, limit + 1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page.stream().limit(limit).map(ConversationStore.Conversation::view).toList());
        var last = page.size() > limit ? page.get(limit - 1) : null;
        out.put("next_cursor", last == null ? null : new Cursor(last.createdAt(), last.id()).encode());
        return ResponseEntity.ok(out);
    }

    @GetMapping("/{id}")
    ResponseEntity<?> get(@PathVariable("id") UUID id, Authentication auth, HttpServletRequest request) {
        var found = store.find(user(auth), id);
        if (found.isEmpty()) {
            return problems.response(request, 404, null);
        }
        Map<String, Object> view = found.get().view();
        view.put("messages", store.messages(id));
        return ResponseEntity.ok(view);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<?> delete(@PathVariable("id") UUID id, Authentication auth, HttpServletRequest request) {
        UUID user = user(auth);
        if (!store.delete(user, id)) {
            return problems.response(request, 404, null);
        }
        events.publishEvent(new AuditRequested("assistant.conversation_deleted", "ai_conversation", id, null, user, Map.of()));
        return ResponseEntity.noContent().build();
    }

    /** Los rechazos previos al flujo son Problem; con el flujo abierto, los fallos llegan como evento {@code error}. */
    @PostMapping("/{id}/messages")
    ResponseEntity<?> message(@PathVariable("id") UUID id, @RequestBody Map<String, Object> body, Authentication auth,
            HttpServletRequest request, HttpServletResponse response) {
        UUID user = user(auth);
        String role = role(auth);
        var conversation = store.find(user, id).orElse(null);
        if (conversation == null) {
            return problems.response(request, 404, null);
        }
        if (!(body.get("content") instanceof String question) || question.isBlank() || question.length() > 2000) {
            return problems.response(request, 400, null);
        }
        UUID space;
        try {
            space = body.get("space_id") instanceof String s ? UUID.fromString(s) : conversation.spaceId();
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, null);
        }
        if (space == null) {
            return problems.response(request, 400, "space_required", null);
        }
        if (policy.check(space, ALL) != SpaceAccessPolicy.Decision.ALLOWED) {
            return outOfScope(request, space);
        }
        if (!switches.isEnabled(FeatureSwitch.AI_ASSISTANT)) {
            return problems.response(request, 409, "ai_disabled", null);
        }
        if (!gateway.available()) {
            return problems.response(request, 409, "ai_unavailable", null);
        }
        if (!conversation.expiresAt().isAfter(clock.instant())
                || conversation.tokensUsed() >= settings.get().maxConversationTokens()) {
            return problems.response(request, 409, "conversation_expired", null);
        }
        if (!prefilter.allow(user, request.getRemoteAddr())) {
            return tooMany(request, "rate_limited", 60);
        }
        var screened = prefilter.screen(question);
        if (screened.isPresent()) {
            // Primera barrera: sin modelo y sin descontar cuota (R3).
            log.block("prefilter", screened.get(), role, user, space, null, question);
            open(response);
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("message_id", UUID.randomUUID().toString());
            done.put("result_ids", List.of());
            done.put("refusal", "unsafe");
            done.put("omitted_figures", 0);
            send(response, "message.delta", Map.of("text", AnswerScreen.UNSAFE));
            send(response, "message.done", done);
            return null;
        }
        AiBudget.Reservation reservation;
        try {
            reservation = budget.reserve(new AiBudget.ReserveRequest(AiBudget.Feature.ASSISTANT, user,
                    AiBudget.Role.valueOf(role.toUpperCase(java.util.Locale.ROOT)), space, id));
        } catch (AiBudget.BudgetDenied e) {
            return tooMany(request, e.code(), Math.max(1, Duration.between(clock.instant(), e.retryAfter()).toSeconds()));
        }
        var history = store.messages(id);
        store.addMessage(id, "user", question, clock.instant());
        open(response);
        loop.run(new ChatLoop.Turn(user, role, space, id, reservation, question, history), (event, data) -> send(response, event, data));
        return null;
    }

    /** Visible fuera del ámbito → 403; invisible → 404 sin revelar que existe (DLT-037). */
    private ResponseEntity<?> outOfScope(HttpServletRequest request, UUID space) {
        return problems.response(request, policy.check(space, ALL) == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
    }

    private ResponseEntity<?> tooMany(HttpServletRequest request, String code, long seconds) {
        return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(problems.build(request, 429, code, null));
    }

    private static void open(HttpServletResponse response) {
        response.setStatus(200);
        response.setContentType("text/event-stream");
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-Accel-Buffering", "no");
    }

    /** Escribe y vacía cada evento en el acto; si el cliente se fue, el turno termina igual para liquidar la reserva. */
    private void send(HttpServletResponse response, String event, Object data) {
        try {
            response.getOutputStream().write(("event: " + event + "\ndata: " + mapper.writeValueAsString(data) + "\n\n")
                    .getBytes(StandardCharsets.UTF_8));
            response.flushBuffer();
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(AssistantController.class).debug("El cliente cerró el flujo: {}",
                    new UncheckedIOException(e).getClass().getSimpleName());
        }
    }

    private static UUID user(Authentication auth) {
        return ((Actor) auth.getPrincipal()).userId();
    }

    private static String role(Authentication auth) {
        Set<String> granted = auth.getAuthorities().stream().map(a -> a.getAuthority()).collect(java.util.stream.Collectors.toSet());
        return granted.contains("ROLE_admin") ? "admin" : granted.contains("ROLE_operator") ? "operator" : "user";
    }
}
