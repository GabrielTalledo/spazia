package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.internal.ApiSupport;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalService;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Boletines periódicos del espacio y su historial, para operador asignado y administrador (FE-31, NE-06, INV-05). */
@RestController
@RequestMapping("/api/v1/spaces/{space_id}/newsletters")
class NewsletterController {

    private final NewsletterStore store;
    private final NewsletterViews views;
    private final ApprovalService approvals;
    private final ApiSupport api;
    private final Broadcasts broadcasts;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;

    NewsletterController(NewsletterStore store, NewsletterViews views, ApprovalService approvals, ApiSupport api,
                         Broadcasts broadcasts, ApplicationEventPublisher events, TransactionTemplate tx, JsonMapper json,
                         Clock clock) {
        this.store = store;
        this.views = views;
        this.approvals = approvals;
        this.api = api;
        this.broadcasts = broadcasts;
        this.events = events;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    @GetMapping
    ResponseEntity<?> list(@PathVariable("space_id") UUID space, @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        return denied.isPresent() ? denied.get()
                : api.page(cursor, limit, request, (ts, id, size) -> store.page(space, ts, id, size),
                        n -> new Cursor(n.createdAt(), n.id()), views::newsletter);
    }

    @GetMapping("/{newsletter_id}")
    ResponseEntity<?> get(@PathVariable("space_id") UUID space, @PathVariable("newsletter_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return store.find(space, id).<ResponseEntity<?>>map(n -> ResponseEntity.ok(views.newsletter(n)))
                .orElseGet(() -> api.problem(request, 404, null));
    }

    @GetMapping("/{newsletter_id}/issues")
    ResponseEntity<?> issues(@PathVariable("space_id") UUID space, @PathVariable("newsletter_id") UUID id,
                             @RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (store.find(space, id).isEmpty()) {
            return api.problem(request, 404, null);
        }
        return api.page(cursor, limit, request, (ts, after, size) -> store.issues(id, ts, after, size),
                i -> new Cursor(i.scheduledFor(), i.id()), views::issue);
    }

    @PostMapping
    ResponseEntity<?> create(@PathVariable("space_id") UUID space, @RequestBody(required = false) JsonNode body,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        NewsletterInput.Parsed parsed = NewsletterInput.parse(body == null ? json.createObjectNode() : body, json);
        if (parsed.issue().isPresent()) {
            return api.invalid(request, null, parsed.issue().get().field(), parsed.issue().get().message());
        }
        NewsletterInput in = parsed.input();
        UUID id = UUID.randomUUID();
        UUID actor = ApiSupport.actor().orElseThrow().userId();
        Instant now = clock.instant();
        ZoneId zone = broadcasts.zone(space);
        tx.executeWithoutResult(s -> {
            UUID task = store.insertTask(space, in.title(), in.schedule().cron(), zone, id, in.schedule().next(now, zone), actor);
            store.insert(id, space, in, task, actor, now);
            audit("newsletter.created", space, id, Map.of("frequency", in.schedule().frequency()));
        });
        return ResponseEntity.status(201).body(views.newsletter(store.find(space, id).orElseThrow()));
    }

    @PatchMapping("/{newsletter_id}")
    ResponseEntity<?> update(@PathVariable("space_id") UUID space, @PathVariable("newsletter_id") UUID id,
                             @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        NewsletterStore.Newsletter current = store.find(space, id).orElse(null);
        if (current == null) {
            return api.problem(request, 404, null);
        }
        if ("cancelled".equals(current.status())) {
            return api.problem(request, 409, "newsletter_cancelled");
        }
        if (body == null || !body.path("expected_version").isIntegralNumber()) {
            return api.invalid(request, null, "expected_version", "Falta la versión que estás editando.");
        }
        NewsletterInput.Parsed parsed = NewsletterInput.parse(NewsletterInput.merge(current, body, json), json);
        if (parsed.issue().isPresent()) {
            return api.invalid(request, null, parsed.issue().get().field(), parsed.issue().get().message());
        }
        NewsletterInput in = parsed.input();
        boolean saved = tx.execute(s -> {
            boolean done = store.update(current, in, body.path("expected_version").asInt(),
                    in.schedule().next(clock.instant(), broadcasts.zone(space)));
            if (done) {
                audit("newsletter.updated", space, id, Map.of("frequency", in.schedule().frequency()));
            }
            return done;
        });
        return saved ? ResponseEntity.ok(views.newsletter(store.find(space, id).orElseThrow()))
                : api.problem(request, 409, "version_conflict");
    }

    @PostMapping("/{newsletter_id}/cancel")
    ResponseEntity<?> cancel(@PathVariable("space_id") UUID space, @PathVariable("newsletter_id") UUID id,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (store.find(space, id).isEmpty()) {
            return api.problem(request, 404, null);
        }
        boolean cancelled = tx.execute(s -> {
            NewsletterStore.Newsletter n = store.findAndLock(id).orElseThrow();
            if ("cancelled".equals(n.status())) {
                return false;
            }
            store.cancel(n);
            store.pendingIssues(id).forEach(issue -> approvals.withdraw("newsletter_issue", issue, "El boletín se canceló."));
            audit("newsletter.cancelled", space, id, new LinkedHashMap<>());
            return true;
        });
        return cancelled ? ResponseEntity.ok(views.newsletter(store.find(space, id).orElseThrow()))
                : api.problem(request, 409, "newsletter_cancelled");
    }

    private void audit(String action, UUID space, UUID id, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, "newsletter", id, space,
                ApiSupport.actor().map(a -> a.userId()).orElse(null), detail));
    }
}
