package pe.edu.pucp.tesis.spazia.integration.internal;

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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Administración de webhooks por espacio (SPEC-022 R10, R14 a R18; D-44): el secreto se muestra solo al crear o rotar, el destino
 * pasa por el control anti-SSRF al guardarlo y otra vez al enviar, y los cambios exigen segundo factor y quedan auditados.
 */
@RestController
@RequestMapping("/api/v1/spaces/{space_id}/webhooks")
class WebhookController {

    private static final Set<String> TYPES = Set.of("alert.opened", "alert.closed", "report.ready", "task_run.finished",
            "node.status_changed", "webhook.ping");

    private final WebhookStore store;
    private final WebhookOutbox outbox;
    private final SecretCipher cipher;
    private final DestinationGuard guard;
    private final WindowLimiter limiter;
    private final SpaceDirectory spaces;
    private final AdminAccess access;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    WebhookController(WebhookStore store, WebhookOutbox outbox, SecretCipher cipher, DestinationGuard guard, WindowLimiter limiter,
                      SpaceDirectory spaces, AdminAccess access, ProblemFactory problems, ApplicationEventPublisher events,
                      Clock clock) {
        this.store = store;
        this.outbox = outbox;
        this.cipher = cipher;
        this.guard = guard;
        this.limiter = limiter;
        this.spaces = spaces;
        this.access = access;
        this.problems = problems;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping
    ResponseEntity<?> list(@PathVariable("space_id") UUID space, Authentication auth, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, false);
        return denied != null ? denied : ResponseEntity.ok(store.list(space).stream().map(WebhookStore::view).toList());
    }

    @PostMapping
    ResponseEntity<?> create(@PathVariable("space_id") UUID space, @RequestBody Map<String, Object> body, Authentication auth,
                             HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, true);
        if (denied != null) {
            return denied;
        }
        Input in = Input.of(body, null);
        ResponseEntity<?> invalid = validate(req, space, in, null);
        if (invalid != null) {
            return invalid;
        }
        UUID id = UUID.randomUUID();
        String secret = SecretCipher.newSecret();
        store.insert(id, space, in.url(), in.types(), in.description(), cipher.encrypt(id, secret));
        audit("webhook.created", id, space, auth, Map.of("url_host", java.net.URI.create(in.url()).getHost(), "event_types", in.types()));
        Map<String, Object> view = new LinkedHashMap<>(WebhookStore.view(store.find(space, id).orElseThrow()));
        view.put("secret", secret);
        return ResponseEntity.status(201).body(view);
    }

    @PatchMapping("/{webhook_id}")
    ResponseEntity<?> update(@PathVariable("space_id") UUID space, @PathVariable("webhook_id") UUID id,
                             @RequestBody Map<String, Object> body, Authentication auth, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, true);
        Optional<WebhookStore.Hook> hook = store.find(space, id);
        if (denied != null || hook.isEmpty()) {
            return denied != null ? denied : problems.response(req, 404, null);
        }
        Input in = Input.of(body, hook.get());
        if ("disabled".equals(in.status()) && !"disabled".equals(hook.get().status())) {
            return bad(req, "status", "Solo puedes activar o pausar el webhook.");
        }
        ResponseEntity<?> invalid = validate(req, space, in, hook.get());
        if (invalid != null) {
            return invalid;
        }
        boolean reactivated = "active".equals(in.status()) && !"active".equals(hook.get().status());
        store.update(space, id, in.url(), in.types(), in.status(), in.description(), reactivated);
        audit("webhook.updated", id, space, auth, Map.of("status", in.status(), "event_types", in.types()));
        return ResponseEntity.ok(WebhookStore.view(store.find(space, id).orElseThrow()));
    }

    @DeleteMapping("/{webhook_id}")
    ResponseEntity<?> delete(@PathVariable("space_id") UUID space, @PathVariable("webhook_id") UUID id, Authentication auth,
                             HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, true);
        if (denied != null || store.find(space, id).isEmpty()) {
            return denied != null ? denied : problems.response(req, 404, null);
        }
        // Solo un webhook activo tiene entregas en vuelo: en pausa o deshabilitado se borra con su cola (SPEC-022 §2.1 A).
        if (!store.deleteUnlessInFlight(space, id)) {
            return problems.response(req, 409, null);
        }
        audit("webhook.deleted", id, space, auth, Map.of());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{webhook_id}/rotate-secret")
    ResponseEntity<?> rotate(@PathVariable("space_id") UUID space, @PathVariable("webhook_id") UUID id, Authentication auth,
                             HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, true);
        Optional<WebhookStore.Hook> hook = store.find(space, id);
        if (denied != null || hook.isEmpty()) {
            return denied != null ? denied : problems.response(req, 404, null);
        }
        if ("disabled".equals(hook.get().status())) {
            return problems.response(req, 409, null);
        }
        String secret = SecretCipher.newSecret();
        store.rotate(space, id, cipher.encrypt(id, secret));
        audit("webhook.secret_rotated", id, space, auth, Map.of());
        Map<String, Object> view = new LinkedHashMap<>(WebhookStore.view(store.find(space, id).orElseThrow()));
        view.put("secret", secret);
        return ResponseEntity.ok(view);
    }

    @PostMapping("/{webhook_id}/test")
    ResponseEntity<?> test(@PathVariable("space_id") UUID space, @PathVariable("webhook_id") UUID id, Authentication auth,
                           HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, false);
        Optional<WebhookStore.Hook> hook = store.find(space, id);
        if (denied != null || hook.isEmpty()) {
            return denied != null ? denied : problems.response(req, 404, null);
        }
        if (!"active".equals(hook.get().status())) {
            return problems.response(req, 409, null);
        }
        ResponseEntity<?> limited = limit(req, "test:" + id, 5);
        if (limited != null) {
            return limited;
        }
        UUID delivery = outbox.ping(space, id).orElseThrow();
        return ResponseEntity.status(202).body(WebhookStore.view(store.delivery(space, id, delivery).orElseThrow()));
    }

    @GetMapping("/{webhook_id}/deliveries")
    ResponseEntity<?> deliveries(@PathVariable("space_id") UUID space, @PathVariable("webhook_id") UUID id,
                                 @RequestParam(name = "cursor", required = false) String cursor,
                                 @RequestParam(name = "limit", defaultValue = "50") int limit, Authentication auth,
                                 HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, false);
        if (denied != null || store.find(space, id).isEmpty()) {
            return denied != null ? denied : problems.response(req, 404, null);
        }
        if (limit < 1 || limit > 100) {
            return bad(req, "limit", "Usa un valor entre 1 y 100.");
        }
        Cursor after;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (RuntimeException e) {
            return bad(req, "cursor", "El cursor no es válido.");
        }
        List<WebhookStore.Delivery> page = store.deliveries(space, id, after == null ? null : after.ts(),
                after == null ? null : after.id(), limit + 1);
        String next = page.size() > limit ? new Cursor(page.get(limit - 1).createdAt(), page.get(limit - 1).id()).encode() : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page.stream().limit(limit).map(WebhookStore::view).toList());
        out.put("next_cursor", next);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/{webhook_id}/deliveries/{delivery_id}/redeliver")
    ResponseEntity<?> redeliver(@PathVariable("space_id") UUID space, @PathVariable("webhook_id") UUID id,
                                @PathVariable("delivery_id") UUID deliveryId, Authentication auth, HttpServletRequest req) {
        ResponseEntity<?> denied = deny(auth, req, space, false);
        Optional<WebhookStore.Delivery> original = store.delivery(space, id, deliveryId);
        if (denied != null || original.isEmpty()) {
            return denied != null ? denied : problems.response(req, 404, null);
        }
        if (Set.of("pending", "retrying").contains(original.get().state())) {
            return problems.response(req, 409, null);
        }
        // En pausa o deshabilitado no se envía: se rechaza en vez de dejar una copia pendiente sin salida.
        if (!"active".equals(store.find(space, id).orElseThrow().status())) {
            return problems.response(req, 409, null);
        }
        ResponseEntity<?> limited = limit(req, "redeliver:" + id, 20);
        if (limited != null) {
            return limited;
        }
        UUID copy = outbox.redeliver(original.get());
        audit("webhook.redelivered", id, space, auth, Map.of("webhook_delivery_id", deliveryId.toString()));
        return ResponseEntity.status(202).body(WebhookStore.view(store.delivery(space, id, copy).orElseThrow()));
    }

    /** Datos de alta o edición; en la edición, lo ausente conserva el valor guardado. */
    private record Input(String url, List<String> types, String status, String description, boolean typesValid) {

        static Input of(Map<String, Object> body, WebhookStore.Hook current) {
            String url = body.containsKey("url") || current == null ? asString(body.get("url")) : current.url();
            Object rawTypes = body.containsKey("event_types") || current == null ? body.get("event_types") : current.eventTypes();
            List<String> types = new ArrayList<>();
            boolean valid = rawTypes instanceof List<?> l && !l.isEmpty() && l.size() <= 6;
            if (valid) {
                Set<String> seen = new LinkedHashSet<>();
                for (Object o : (List<?>) rawTypes) {
                    valid &= o instanceof String s && TYPES.contains(s) && seen.add(s);
                }
                types.addAll(seen);
            }
            String status = body.containsKey("status") || current == null
                    ? (body.get("status") == null ? "active" : asString(body.get("status"))) : current.status();
            String description = body.containsKey("description") || current == null ? asString(body.get("description"))
                    : current.description();
            return new Input(url, types, status, description, valid);
        }

        private static String asString(Object o) {
            return o instanceof String s ? s : null;
        }
    }

    private ResponseEntity<?> validate(HttpServletRequest req, UUID space, Input in, WebhookStore.Hook current) {
        List<FieldIssue> issues = new ArrayList<>();
        if (in.url() == null || !in.url().startsWith("https://") || in.url().length() > 2048) {
            issues.add(new FieldIssue("url", "Usa una dirección https:// de hasta 2048 caracteres."));
        }
        if (!in.typesValid()) {
            issues.add(new FieldIssue("event_types", "Elige de 1 a 6 tipos de evento distintos."));
        }
        if (!Set.of("active", "paused", "disabled").contains(String.valueOf(in.status()))) {
            issues.add(new FieldIssue("status", "Usa activo o pausado."));
        }
        if (in.description() != null && in.description().length() > 200) {
            issues.add(new FieldIssue("description", "La descripción admite hasta 200 caracteres."));
        }
        if (!issues.isEmpty()) {
            return problems.response(req, 400, issues);
        }
        // Pausar sin cambiar la dirección no depende del DNS: el envío vuelve a validarla siempre (R14).
        boolean pausing = current != null && "paused".equals(in.status()) && current.url().equals(in.url());
        if (!pausing && !allowed(in.url())) {
            return problems.response(req, 400, "destination_not_allowed",
                    List.of(new FieldIssue("url", "Ese destino no está permitido: usa un servidor público por https en el puerto 443.")));
        }
        if (store.urlTaken(space, in.url(), current == null ? null : current.id())) {
            return problems.response(req, 409, List.of(new FieldIssue("url", "Ya existe un webhook con esa dirección en el espacio.")));
        }
        return null;
    }

    private boolean allowed(String url) {
        try {
            guard.check(url);
            return true;
        } catch (DestinationGuard.Blocked e) {
            return false;
        }
    }

    private ResponseEntity<?> deny(Authentication auth, HttpServletRequest req, UUID space, boolean totp) {
        if (!access.isAdmin(auth)) {
            return problems.response(req, 403, null);
        }
        if (totp && !access.totpRecent(req)) {
            return problems.response(req, 403, "totp_required", null);
        }
        return spaces.profile(space).isPresent() ? null : problems.response(req, 404, null);
    }

    private ResponseEntity<?> limit(HttpServletRequest req, String subject, int perHour) {
        WindowLimiter.Window w = limiter.hit("webhook_admin", subject, perHour, Duration.ofHours(1), clock.instant());
        return w.allowed() ? null : ResponseEntity.status(429).header("Retry-After", Long.toString(w.resetSeconds()))
                .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(problems.build(req, 429, null));
    }

    private ResponseEntity<?> bad(HttpServletRequest req, String field, String message) {
        return problems.response(req, 400, List.of(new FieldIssue(field, message)));
    }

    private void audit(String action, UUID id, UUID space, Authentication auth, Map<String, Object> detail) {
        events.publishEvent(new AuditRequested(action, "webhook", id, space, AdminAccess.actorId(auth), detail));
    }
}
