package pe.edu.pucp.tesis.spazia.booking.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de reservas (RF-10, FE-02, FE-03, AP-12, AP-13): reservar, cancelar, registrar asistencia y listar las del espacio o las propias.
 * Autoriza por espacio en el servidor (INV-05); los rechazos de política salen como Problem con su {@code code} estable.
 */
@RestController
class ReservationController {

    private final ReservationService service;
    private final BookingStore store;
    private final BookingAccess access;

    ReservationController(ReservationService service, BookingStore store, BookingAccess access) {
        this.service = service;
        this.store = store;
        this.access = access;
    }

    @PostMapping("/api/v1/spaces/{space_id}/reservations")
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Caller caller = access.caller();
        if (caller.userId() == null) {
            return access.problem(request, new BookingException(403, null, null));
        }
        List<FieldIssue> issues = new ArrayList<>();
        var from = BookingViews.instant(text(body, "starts_at", issues), "starts_at", issues);
        var to = BookingViews.instant(text(body, "ends_at", issues), "ends_at", issues);
        JsonNode party = body.path("party_size");
        if (!party.isInt() || party.asInt() < 1) {
            issues.add(new FieldIssue("party_size", "Indica cuántas personas serán, al menos una."));
        }
        if (!issues.isEmpty()) {
            return access.badRequest(request, issues);
        }
        try {
            return ResponseEntity.status(201).body(BookingViews.reservation(service.create(spaceId, caller.userId(), from, to, party.asInt())));
        } catch (BookingException e) {
            return access.problem(request, e);
        }
    }

    @PostMapping("/api/v1/spaces/{space_id}/reservations/{reservation_id}/cancel")
    ResponseEntity<?> cancel(@PathVariable("space_id") UUID spaceId, @PathVariable("reservation_id") UUID reservationId,
                             @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        // Un motivo que no sea texto (número, objeto o nulo explícito) se rechaza en lugar de convertirse en cadena.
        JsonNode raw = body == null || body.isNull() ? null : body.get("reason");
        String reason = raw == null ? null : raw.isString() ? raw.asString().strip() : "";
        if (reason != null && (reason.isEmpty() || reason.length() > 200)) {
            return access.problem(request, new BookingException(400, null, null,
                    List.of(new FieldIssue("reason", "El motivo debe ser un texto de 1 a 200 caracteres."))));
        }
        Caller caller = access.caller();
        try {
            return ResponseEntity.ok(BookingViews.reservation(service.cancel(spaceId, reservationId, caller.userId(), caller.role(),
                    reason)));
        } catch (BookingException e) {
            return access.problem(request, e);
        }
    }

    @PostMapping("/api/v1/spaces/{space_id}/reservations/{reservation_id}/check-in")
    ResponseEntity<?> checkIn(@PathVariable("space_id") UUID spaceId, @PathVariable("reservation_id") UUID reservationId,
                              HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        try {
            return ResponseEntity.ok(BookingViews.reservation(service.checkIn(spaceId, reservationId, access.caller().userId())));
        } catch (BookingException e) {
            return access.problem(request, e);
        }
    }

    @GetMapping("/api/v1/spaces/{space_id}/reservations")
    ResponseEntity<?> listBySpace(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                                  @RequestParam(name = "to", required = false) String to,
                                  @RequestParam(name = "cursor", required = false) String cursor,
                                  @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.STAFF, request);
        return denied.isPresent() ? denied.get() : page(null, spaceId, from, to, cursor, limit, request);
    }

    @GetMapping("/api/v1/me/reservations")
    ResponseEntity<?> listMine(@RequestParam(name = "from", required = false) String from,
                               @RequestParam(name = "to", required = false) String to,
                               @RequestParam(name = "cursor", required = false) String cursor,
                               @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        Caller caller = access.caller();
        if (caller.userId() == null) {
            return access.problem(request, new BookingException(403, null, null));
        }
        return page(caller.userId(), null, from, to, cursor, limit, request);
    }

    private ResponseEntity<?> page(UUID userId, UUID spaceId, String from, String to, String cursor, Integer limit,
                                   HttpServletRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        var start = BookingViews.instant(from, "from", issues);
        var end = BookingViews.instant(to, "to", issues);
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
            return access.badRequest(request, issues);
        }
        var rows = store.page(userId, spaceId, start, end, after == null ? null : after.ts(), after == null ? null : after.id(), size + 1);
        return ResponseEntity.ok(BookingViews.page(rows, size));
    }

    private static String text(JsonNode body, String field, List<FieldIssue> issues) {
        JsonNode n = body.path(field);
        if (!n.isString()) {
            issues.add(new FieldIssue(field, "Indica la fecha y hora."));
            return null;
        }
        return n.asString();
    }
}
