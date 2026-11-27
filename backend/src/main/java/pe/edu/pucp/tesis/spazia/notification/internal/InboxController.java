package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/** Centro de notificaciones de la plataforma (FE-36): bandeja paginada, lectura individual y lectura masiva de la persona en sesión. */
@RestController
class InboxController {

    private final InboxStore inbox;
    private final ProblemFactory problems;
    private final Clock clock;

    InboxController(InboxStore inbox, ProblemFactory problems, Clock clock) {
        this.inbox = inbox;
        this.problems = problems;
        this.clock = clock;
    }

    /** Actor de la petición; vacío sin sesión con persona (la cadena web ya respondió 401 en ese caso). */
    static Optional<Actor> actor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? Optional.of(a) : Optional.empty();
    }

    @GetMapping("/api/v1/me/notifications")
    ResponseEntity<?> list(@RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit,
                           @RequestParam(name = "unread", required = false) Boolean unread, HttpServletRequest request) {
        Optional<Actor> me = actor();
        if (me.isEmpty()) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        int size = limit == null ? 50 : limit;
        if (size < 1 || size > 100) {
            issues.add(new FieldIssue("limit", "El tamaño de página debe estar entre 1 y 100."));
        }
        Cursor after = null;
        if (cursor != null) {
            try {
                after = Cursor.decode(cursor);
            } catch (IllegalArgumentException e) {
                issues.add(new FieldIssue("cursor", "El cursor no es válido."));
            }
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<Map<String, Object>> rows = inbox.page(me.get().userId(), Boolean.TRUE.equals(unread), after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Map<String, Object> last = rows.get(size - 1);
            next = new Cursor(Instant.parse((String) last.get("created_at")), (UUID) last.get("notification_id")).encode();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", rows);
        body.put("next_cursor", next);
        return ResponseEntity.ok(body);
    }

    @PostMapping("/api/v1/me/notifications/{notification_id}/read")
    ResponseEntity<?> read(@PathVariable("notification_id") UUID id, HttpServletRequest request) {
        Optional<Actor> me = actor();
        if (me.isEmpty()) {
            return problems.response(request, 403, null);
        }
        return inbox.markRead(me.get().userId(), id, clock.instant()) ? ResponseEntity.noContent().build()
                : problems.response(request, 404, null);
    }

    @PostMapping("/api/v1/me/notifications/read-all")
    ResponseEntity<?> readAll(@RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Optional<Actor> me = actor();
        if (me.isEmpty()) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Instant before = null;
        UUID space = null;
        if (body != null && !body.isNull() && !body.isMissingNode()) {
            if (!body.isObject()) {
                issues.add(new FieldIssue("body", "Envía un objeto con los filtros."));
            } else {
                for (String field : body.propertyNames()) {
                    if (!"before".equals(field) && !"space_id".equals(field)) {
                        issues.add(new FieldIssue(field, "Campo no admitido."));
                    }
                }
                before = parseInstant(body.path("before"), issues);
                space = parseUuid(body.path("space_id"), issues);
            }
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        return ResponseEntity.ok(Map.of("updated", inbox.markAllRead(me.get().userId(), before, space, clock.instant())));
    }

    private static Instant parseInstant(JsonNode n, List<FieldIssue> issues) {
        if (n.isMissingNode()) {
            return null;
        }
        try {
            return Instant.parse(n.asString(""));
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue("before", "Indica una fecha y hora válidas."));
            return null;
        }
    }

    private static UUID parseUuid(JsonNode n, List<FieldIssue> issues) {
        if (n.isMissingNode()) {
            return null;
        }
        try {
            return UUID.fromString(n.asString(""));
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("space_id", "El espacio no es válido."));
            return null;
        }
    }
}
