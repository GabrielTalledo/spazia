package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Mensajes de pantalla del espacio (FE-117, SD-04): {@code listDisplayMessages}, {@code createDisplayMessage} y
 * {@code cancelDisplayMessage}. Operador (solo sus espacios) y administrador; un nodo de otro espacio responde 404 (DLT-037).
 * Cada creación y cancelación deja una fila de auditoría (FE-61).
 */
@RestController
class DisplayMessageController {

    private static final Set<String> SEVERITIES = Set.of("info", "warning", "critical");
    /** Tipo de mensaje opcional de command.v1 (CAMBIO-017); nulo: el nodo usa la severidad. */
    static final Set<String> STYLES = Set.of("announcement", "info", "caution", "warning", "alert");
    private static final int DEFAULT_LIMIT = 50;

    private final DisplayMessageService messages;
    private final NodeStore nodes;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final AuditTrail audit;
    private final TransactionTemplate transaction;
    private final Clock clock;

    DisplayMessageController(DisplayMessageService messages, NodeStore nodes, NodeAccess access, ProblemFactory problems,
                             AuditTrail audit, TransactionTemplate transaction, Clock clock) {
        this.messages = messages;
        this.nodes = nodes;
        this.access = access;
        this.problems = problems;
        this.audit = audit;
        this.transaction = transaction;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/display-messages")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = guard(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño de página va de 1 a 100.")));
        }
        Cursor before;
        try {
            before = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<DisplayMessageStore.Row> rows = messages.list(spaceId, before, size + 1);
        boolean more = rows.size() > size;
        List<DisplayMessageStore.Row> page = more ? rows.subList(0, size) : rows;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page.stream().map(DisplayMessageController::view).toList());
        out.put("next_cursor", more ? new Cursor(page.get(size - 1).startsAt(), page.get(size - 1).id()).encode() : null);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/api/v1/spaces/{space_id}/display-messages")
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = guard(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> shape = new ArrayList<>();
        String text = body.path("text").isString() ? body.get("text").asString().trim() : "";
        if (text.isEmpty() || text.length() > 140) {
            shape.add(new FieldIssue("text", "El texto debe tener de 1 a 140 caracteres."));
        }
        String severity = body.path("severity").asString("");
        if (!SEVERITIES.contains(severity)) {
            shape.add(new FieldIssue("severity", "La severidad debe ser info, warning o critical."));
        }
        JsonNode styleNode = body.path("style");
        String style = styleNode.isMissingNode() || styleNode.isNull() ? null : styleNode.asString("");
        if (style != null && !STYLES.contains(style)) {
            shape.add(new FieldIssue("style", "El tipo de mensaje debe ser announcement, info, caution, warning o alert."));
        }
        Instant ends = instant(body, "ends_at", shape, true);
        Instant starts = instant(body, "starts_at", shape, false);
        UUID nodeId = uuid(body, "node_id", shape);
        if (!shape.isEmpty()) {
            return problems.response(request, 400, shape);
        }
        if (nodeId != null && nodes.find(nodeId).filter(n -> spaceId.equals(n.spaceId())).isEmpty()) {
            return problems.response(request, 404, null);
        }
        List<FieldIssue> window = checkWindow(starts, ends);
        if (!window.isEmpty()) {
            return problems.response(request, 422, window);
        }
        Caller caller = access.caller();
        DisplayMessageStore.Row m = messages.create(spaceId, nodeId, text, severity, style, starts, ends, "user", caller.userId());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("severity", m.severity());
        detail.put("style", m.style());
        detail.put("node_id", m.nodeId() == null ? null : m.nodeId().toString());
        detail.put("starts_at", m.startsAt().toString());
        detail.put("ends_at", m.endsAt().toString());
        transaction.executeWithoutResult(
                s -> audit.user("display_message.create", "display_message", m.id(), spaceId, caller.userId(), detail));
        return ResponseEntity.status(201).body(view(m));
    }

    @PostMapping("/api/v1/spaces/{space_id}/display-messages/{display_message_id}/cancel")
    ResponseEntity<?> cancel(@PathVariable("space_id") UUID spaceId, @PathVariable("display_message_id") UUID id,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = guard(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (messages.find(id).filter(m -> spaceId.equals(m.spaceId())).isEmpty()) {
            return problems.response(request, 404, null);
        }
        Caller caller = access.caller();
        Optional<DisplayMessageStore.Row> cancelled = messages.cancel(id, caller.userId());
        if (cancelled.isEmpty()) {
            return problems.response(request, 409, null);
        }
        Map<String, Object> detail = Map.of("was_active", cancelled.get().lastCommandId() != null);
        transaction.executeWithoutResult(
                s -> audit.user("display_message.cancel", "display_message", id, spaceId, caller.userId(), detail));
        return ResponseEntity.ok(view(cancelled.get()));
    }

    private Optional<ResponseEntity<?>> guard(UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(access.caller(), NodeAccess.STAFF, request);
        return denied.isPresent() ? denied : access.checkSpace(spaceId, NodeAccess.STAFF, request);
    }

    /** Ventana válida: fin posterior al inicio y a la hora actual, y de a lo sumo una hora (máximo de {@code ttl_s}). */
    private List<FieldIssue> checkWindow(Instant starts, Instant ends) {
        Instant now = clock.instant();
        Instant from = starts == null || starts.isBefore(now) ? now : starts;
        List<FieldIssue> issues = new ArrayList<>();
        if (!ends.isAfter(from)) {
            issues.add(new FieldIssue("ends_at", "El fin debe ser posterior al inicio y a la hora actual."));
        } else if (Duration.between(from, ends).compareTo(DisplayMessageService.MAX_DURATION) > 0) {
            issues.add(new FieldIssue("ends_at", "Un mensaje puede mostrarse hasta 1 hora."));
        }
        return issues;
    }

    private static Instant instant(JsonNode body, String field, List<FieldIssue> issues, boolean required) {
        JsonNode n = body.path(field);
        if (n.isMissingNode() || n.isNull()) {
            if (required) {
                issues.add(new FieldIssue(field, "Indica la fecha y hora."));
            }
            return null;
        }
        try {
            return Instant.parse(n.asString(""));
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "La fecha y hora no es válida."));
            return null;
        }
    }

    private static UUID uuid(JsonNode body, String field, List<FieldIssue> issues) {
        JsonNode n = body.path(field);
        if (n.isMissingNode() || n.isNull()) {
            return null;
        }
        try {
            return UUID.fromString(n.asString(""));
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue(field, "El identificador no es válido."));
            return null;
        }
    }

    static Map<String, Object> view(DisplayMessageStore.Row m) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("display_message_id", m.id());
        v.put("space_id", m.spaceId());
        v.put("node_id", m.nodeId());
        v.put("text", m.text());
        v.put("severity", m.severity());
        v.put("style", m.style());
        v.put("starts_at", m.startsAt().toString());
        v.put("ends_at", m.endsAt().toString());
        v.put("status", m.status());
        v.put("origin_kind", m.originKind());
        v.put("last_command_id", m.lastCommandId());
        v.put("created_at", m.createdAt().toString());
        v.put("cancelled_at", m.cancelledAt() == null ? null : m.cancelledAt().toString());
        return v;
    }
}
