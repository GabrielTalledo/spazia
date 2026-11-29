package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.internal.ApiSupport;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;

/**
 * Encuestas breves del espacio (FE-38, SPEC-026 R9): operador asignado y administrador las crean, editan en borrador, publican y
 * cierran; la persona usuaria solo ve las abiertas y si ya respondió (INV-05, DLT-037).
 */
@RestController
class SurveyController {

    private static final Set<String> ALL = Set.of("user", "operator", "admin");
    private static final Set<String> STATUSES = Set.of("draft", "open", "closed");
    private static final String BASE = "/api/v1/spaces/{space_id}/surveys";

    private final ApiSupport api;
    private final SurveyStore store;
    private final SurveyParticipation participation;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    SurveyController(ApiSupport api, SurveyStore store, SurveyParticipation participation, TransactionTemplate tx,
                     ApplicationEventPublisher events, Clock clock) {
        this.api = api;
        this.store = store;
        this.participation = participation;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping(BASE)
    ResponseEntity<?> list(@PathVariable("space_id") UUID space, @RequestParam(name = "status", required = false) String status,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", defaultValue = "20") int limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (status != null && !STATUSES.contains(status)) {
            return api.invalid(request, null, "status", "Elige borrador, abierta o cerrada.");
        }
        Optional<UUID> reader = reader();
        if (reader.isPresent() && status != null && !"open".equals(status)) {
            return api.invalid(request, null, "status", "Solo puedes ver las encuestas abiertas.");
        }
        Instant now = clock.instant();
        String filter = reader.isPresent() ? "open" : status;
        return api.page(cursor, limit, request, (ts, id, size) -> store.page(space, filter, ts, id, size, now),
                s -> new Cursor(s.createdAt(), s.id()), s -> view(s, reader));
    }

    @GetMapping(BASE + "/{survey_id}")
    ResponseEntity<?> get(@PathVariable("space_id") UUID space, @PathVariable("survey_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<UUID> reader = reader();
        return store.find(space, id, clock.instant()).filter(s -> reader.isEmpty() || "open".equals(s.status()))
                .<ResponseEntity<?>>map(s -> ResponseEntity.ok(view(s, reader)))
                .orElseGet(() -> api.problem(request, 404, null));
    }

    @PostMapping(BASE)
    ResponseEntity<?> create(@PathVariable("space_id") UUID space, @RequestBody(required = false) JsonNode body,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return validated(request, () -> {
            SurveyInput.fields(body, Set.of("title", "questions", "closes_at"));
            Instant now = clock.instant();
            String title = SurveyInput.title(body.path("title"));
            List<SurveyInput.Question> questions = SurveyInput.questions(body.path("questions"));
            Instant closes = SurveyInput.closesAt(body.path("closes_at"), now);
            UUID id = UUID.randomUUID();
            tx.executeWithoutResult(s -> {
                store.insert(id, space, title, closes, actor(), now);
                store.replaceQuestions(space, id, questions);
                audit("survey.created", space, id);
            });
            return ResponseEntity.status(201).body(view(store.find(space, id, now).orElseThrow(), Optional.empty()));
        });
    }

    @PatchMapping(BASE + "/{survey_id}")
    ResponseEntity<?> update(@PathVariable("space_id") UUID space, @PathVariable("survey_id") UUID id,
                             @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Instant now = clock.instant();
        SurveyStore.Survey current = store.find(space, id, now).orElse(null);
        if (current == null) {
            return api.problem(request, 404, null);
        }
        if (!"draft".equals(current.status())) {
            return api.problem(request, 409, "survey_not_draft");
        }
        return validated(request, () -> {
            SurveyInput.fields(body, Set.of("title", "questions", "closes_at", "expected_version"));
            JsonNode expected = body.path("expected_version");
            if (!expected.isIntegralNumber()) {
                throw new SurveyInput.Invalid(null, "expected_version", "Indica la versión que estás editando.");
            }
            String title = body.has("title") ? SurveyInput.title(body.path("title")) : current.title();
            List<SurveyInput.Question> questions = body.has("questions") ? SurveyInput.questions(body.path("questions")) : null;
            Instant closes = body.has("closes_at") ? SurveyInput.closesAt(body.path("closes_at"), now) : current.closesAt();
            boolean saved = tx.execute(s -> {
                if (!store.update(space, id, expected.asInt(), title, closes)) {
                    return false;
                }
                if (questions != null) {
                    store.replaceQuestions(space, id, questions);
                }
                audit("survey.updated", space, id);
                return true;
            });
            return saved ? ResponseEntity.ok(view(store.find(space, id, now).orElseThrow(), Optional.empty()))
                    : api.problem(request, 409, "version_conflict");
        });
    }

    @PostMapping(BASE + "/{survey_id}/publish")
    ResponseEntity<?> publish(@PathVariable("space_id") UUID space, @PathVariable("survey_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Instant now = clock.instant();
        SurveyStore.Survey current = store.find(space, id, now).orElse(null);
        if (current == null) {
            return api.problem(request, 404, null);
        }
        if (!"draft".equals(current.status())) {
            return api.problem(request, 409, "survey_not_draft");
        }
        if (current.closesAt() != null && !current.closesAt().isAfter(now)) {
            return api.invalid(request, null, "closes_at", "El plazo ya venció; cambia la fecha de cierre antes de publicar.");
        }
        boolean published = tx.execute(s -> {
            if (!store.publish(space, id, now)) {
                return false;
            }
            audit("survey.published", space, id);
            events.publishEvent(new SurveyPublished(id, space));
            return true;
        });
        return published ? ResponseEntity.ok(view(store.find(space, id, now).orElseThrow(), Optional.empty()))
                : api.problem(request, 409, "survey_not_draft");
    }

    @PostMapping(BASE + "/{survey_id}/close")
    ResponseEntity<?> close(@PathVariable("space_id") UUID space, @PathVariable("survey_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Instant now = clock.instant();
        if (store.find(space, id, now).isEmpty()) {
            return api.problem(request, 404, null);
        }
        boolean closed = tx.execute(s -> {
            if (!store.close(space, id, now)) {
                return false;
            }
            audit("survey.closed", space, id);
            return true;
        });
        return closed ? ResponseEntity.ok(view(store.find(space, id, now).orElseThrow(), Optional.empty()))
                : api.problem(request, 409, "survey_not_open");
    }

    /** Presente solo cuando quien consulta tiene el rol {@code user}. */
    private static Optional<UUID> reader() {
        return ApiSupport.actor().filter(a -> "user".equals(a.role())).map(Actor::userId);
    }

    private static UUID actor() {
        return ApiSupport.actor().map(Actor::userId).orElseThrow();
    }

    private ResponseEntity<?> validated(HttpServletRequest request, Supplier<ResponseEntity<?>> action) {
        try {
            return action.get();
        } catch (SurveyInput.Invalid e) {
            return api.invalid(request, e.code, e.field, e.getMessage());
        }
    }

    private Map<String, Object> view(SurveyStore.Survey s, Optional<UUID> reader) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("survey_id", s.id());
        m.put("space_id", s.space());
        m.put("title", s.title());
        m.put("questions", store.questions(s.id()).stream().map(SurveyController::question).toList());
        m.put("status", s.status());
        m.put("opens_at", s.opensAt() == null ? null : s.opensAt().toString());
        m.put("closes_at", s.closesAt() == null ? null : s.closesAt().toString());
        reader.ifPresent(user -> m.put("answered", participation.answeredAmong(user, List.of(s.id())).contains(s.id())));
        m.put("version", s.version());
        return m;
    }

    private static Map<String, Object> question(SurveyInput.Question q) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("question_id", q.id());
        m.put("kind", q.kind());
        m.put("prompt", q.prompt());
        if (q.options() != null) {
            m.put("options", q.options());
        }
        return m;
    }

    private void audit(String action, UUID space, UUID id) {
        events.publishEvent(new AuditRequested(action, "survey", id, space, actor(), Map.of()));
    }
}
