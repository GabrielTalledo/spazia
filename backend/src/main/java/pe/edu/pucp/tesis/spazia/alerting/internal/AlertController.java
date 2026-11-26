package pe.edu.pucp.tesis.spazia.alerting.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertAccess.AlertException;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertStore.AlertRow;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de alertas (RF-12, FE-44, AP-09): lista por cursor, detalle, reconocer, silenciar y cerrar. Solo operador y administrador del
 * espacio (INV-05); un estado inválido responde 409 con su motivo en español.
 */
@RestController
class AlertController {

    private static final Set<String> STATES = Set.of("open", "acknowledged", "closing", "closed", "active");

    private final AlertStore store;
    private final AlertService service;
    private final AlertAccess access;

    AlertController(AlertStore store, AlertService service, AlertAccess access) {
        this.store = store;
        this.service = service;
        this.access = access;
    }

    @GetMapping("/api/v1/spaces/{space_id}/alerts")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "state", required = false) String state,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false, defaultValue = "50") int limit, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        if (state != null && !STATES.contains(state)) {
            issues.add(new FieldIssue("state", "Usa open, acknowledged, closing, closed o active."));
        }
        if (limit < 1 || limit > 100) {
            issues.add(new FieldIssue("limit", "Debe estar entre 1 y 100."));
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
            return access.badRequest(request, issues);
        }
        List<AlertRow> rows = store.page(spaceId, state, after, limit + 1);
        boolean more = rows.size() > limit;
        List<AlertRow> page = more ? rows.subList(0, limit) : rows;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", page.stream().map(AlertViews::alert).toList());
        AlertRow last = page.isEmpty() ? null : page.get(page.size() - 1);
        body.put("next_cursor", more ? new Cursor(last.openedAt(), last.alertId()).encode() : null);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/spaces/{space_id}/alerts/{alert_id}")
    ResponseEntity<?> get(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_id") UUID alertId, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return store.byId(spaceId, alertId).<ResponseEntity<?>>map(a -> ResponseEntity.ok(AlertViews.alert(a)))
                .orElseGet(() -> access.notFound(request));
    }

    @PostMapping("/api/v1/spaces/{space_id}/alerts/{alert_id}/ack")
    ResponseEntity<?> acknowledge(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_id") UUID alertId,
                                  HttpServletRequest request) {
        return act(spaceId, request, () -> service.acknowledge(spaceId, alertId, access.actorId()));
    }

    @PostMapping("/api/v1/spaces/{space_id}/alerts/{alert_id}/close")
    ResponseEntity<?> close(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_id") UUID alertId, HttpServletRequest request) {
        return act(spaceId, request, () -> service.close(spaceId, alertId, access.actorId()));
    }

    @PostMapping("/api/v1/spaces/{space_id}/alerts/{alert_id}/silence")
    ResponseEntity<?> silence(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_id") UUID alertId,
                              @RequestBody JsonNode body, HttpServletRequest request) {
        JsonNode minutes = body.path("minutes");
        if (!minutes.isInt() || minutes.asInt() < 5 || minutes.asInt() > 480) {
            var denied = access.check(spaceId, request);
            return denied.isPresent() ? denied.get()
                    : access.badRequest(request, List.of(new FieldIssue("minutes", "Indica entre 5 y 480 minutos.")));
        }
        return act(spaceId, request, () -> service.silence(spaceId, alertId, access.actorId(), minutes.asInt()));
    }

    private ResponseEntity<?> act(UUID spaceId, HttpServletRequest request, Supplier<AlertRow> action) {
        var denied = access.check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        try {
            return ResponseEntity.ok(AlertViews.alert(action.get()));
        } catch (AlertException e) {
            return e.getMessage() == null && e.code() == null ? access.notFound(request) : access.problem(request, e);
        }
    }
}
