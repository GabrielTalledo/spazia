package pe.edu.pucp.tesis.spazia.booking.internal.events;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingRateLimit;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingViews;
import pe.edu.pucp.tesis.spazia.booking.internal.Paging;
import pe.edu.pucp.tesis.spazia.booking.internal.RequestFields;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore.EventRow;
import pe.edu.pucp.tesis.spazia.booking.internal.events.EventStore.Registration;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.UserNames;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de eventos e inscripciones (FE-10, R1–R4) y de asistencia (IND-18, R22). El rol {@code user} solo ve eventos públicos; los
 * nombres de las personas inscritas salen solo para el personal del espacio (INV-05).
 */
@RestController
class EventController {

    private static final String EVENTS = "/api/v1/spaces/{space_id}/events";
    private static final String REGISTRATIONS = EVENTS + "/{event_id}/registrations";

    private final EventService service;
    private final EventStore store;
    private final AttendanceService attendance;
    private final BookingAccess access;
    private final UserNames names;
    private final BookingRateLimit limits;

    EventController(EventService service, EventStore store, AttendanceService attendance, BookingAccess access, UserNames names,
                    BookingRateLimit limits) {
        this.service = service;
        this.store = store;
        this.attendance = attendance;
        this.access = access;
        this.names = names;
        this.limits = limits;
    }

    @GetMapping(EVENTS)
    List<Map<String, Object>> list(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                                   @RequestParam(name = "to", required = false) String to) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        List<FieldIssue> issues = new ArrayList<>();
        Instant start = BookingViews.instant(from, "from", issues);
        Instant end = BookingViews.instant(to, "to", issues);
        if (!issues.isEmpty()) {
            throw new BookingException(400, null, null, issues);
        }
        return store.list(spaceId, start, end, !staff(caller)).stream().map(EventController::view).toList();
    }

    @PostMapping(EVENTS)
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        Caller caller = access.require(spaceId, BookingAccess.STAFF);
        return ResponseEntity.status(201).body(view(service.create(spaceId, caller.userId(), draft(body, null))));
    }

    @PatchMapping(EVENTS + "/{event_id}")
    Map<String, Object> update(@PathVariable("space_id") UUID spaceId, @PathVariable("event_id") UUID eventId,
                               @RequestBody JsonNode body) {
        Caller caller = access.require(spaceId, BookingAccess.STAFF);
        EventRow current = service.visible(spaceId, eventId, true);
        return view(service.update(spaceId, eventId, caller.userId(), draft(body, current)));
    }

    @PostMapping(REGISTRATIONS)
    ResponseEntity<?> register(@PathVariable("space_id") UUID spaceId, @PathVariable("event_id") UUID eventId,
                               @RequestBody(required = false) JsonNode body) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        if (body != null && !body.isEmpty()) {
            RequestFields fields = new RequestFields(body);
            fields.reject("body", "La inscripción no admite datos: inscribe a la persona de la sesión.");
            fields.check();
        }
        limits.check(BookingRateLimit.Action.EVENT_REGISTRATION, caller.userId());
        Registration r = service.register(spaceId, eventId, caller.userId(), staff(caller));
        return ResponseEntity.status(201).body(view(r, null));
    }

    @GetMapping(REGISTRATIONS)
    Map<String, Object> registrations(@PathVariable("space_id") UUID spaceId, @PathVariable("event_id") UUID eventId,
                                      @RequestParam(name = "cursor", required = false) String cursor,
                                      @RequestParam(name = "limit", required = false) Integer limit) {
        access.require(spaceId, BookingAccess.STAFF);
        service.visible(spaceId, eventId, true);
        Paging paging = Paging.of(cursor, limit);
        List<Registration> rows = store.page(eventId, null, paging.afterTs(), paging.afterId(), paging.fetch());
        Map<UUID, String> display = names.displayNames(rows.stream().map(Registration::userId).toList());
        return paging.page(rows, r -> view(r, display.get(r.userId())), r -> new Cursor(r.registeredAt(), r.registrationId()));
    }

    @PostMapping(REGISTRATIONS + "/{registration_id}/cancel")
    Map<String, Object> cancel(@PathVariable("space_id") UUID spaceId, @PathVariable("event_id") UUID eventId,
                               @PathVariable("registration_id") UUID registrationId) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        return view(service.cancel(spaceId, eventId, registrationId, caller.userId()), null);
    }

    @GetMapping("/api/v1/me/event-registrations")
    Map<String, Object> mine(@RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "limit", required = false) Integer limit) {
        Caller caller = access.requireCaller();
        Paging paging = Paging.of(cursor, limit);
        List<Registration> rows = store.page(null, caller.userId(), paging.afterTs(), paging.afterId(), paging.fetch());
        return paging.page(rows, r -> view(r, null), r -> new Cursor(r.registeredAt(), r.registrationId()));
    }

    @GetMapping(EVENTS + "/{event_id}/attendance")
    Map<String, Object> attendance(@PathVariable("space_id") UUID spaceId, @PathVariable("event_id") UUID eventId) {
        access.require(spaceId, BookingAccess.STAFF);
        return attendance.of(service.visible(spaceId, eventId, true)).view();
    }

    private static boolean staff(Caller caller) {
        return !"user".equals(caller.role());
    }

    /** Cuerpo de {@code SpaceEvent}; al editar, lo ausente conserva el valor vigente ({@code capacity: null} quita el cupo). */
    private static EventService.Draft draft(JsonNode body, EventRow current) {
        RequestFields f = new RequestFields(body);
        boolean editing = current != null;
        Instant from = f.instant("starts_at", editing ? current.startsAt() : null);
        Instant to = f.instant("ends_at", editing ? current.endsAt() : null);
        String title = f.text("title", editing ? current.title() : null, 1, 120);
        String description = f.text("description", editing ? current.description() : "", 0, 2000);
        boolean isPublic = f.bool("is_public", editing ? current.isPublic() : null);
        boolean open = f.bool("registration_open", editing ? current.registrationOpen() : Boolean.TRUE);
        Integer capacity = editing ? current.capacity() : null;
        if (f.has("capacity")) {
            capacity = null;
            if (!body.path("capacity").isNull()) {
                capacity = f.integer("capacity", null, 1, 10_000);
            }
        }
        if (from != null && to != null && !from.isBefore(to)) {
            f.reject("ends_at", "El fin debe ser posterior al inicio.");
        }
        f.check();
        return new EventService.Draft(from, to, title, description, isPublic, capacity, open);
    }

    static Map<String, Object> view(EventRow e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event_id", e.eventId());
        m.put("starts_at", e.startsAt().toString());
        m.put("ends_at", e.endsAt().toString());
        m.put("title", e.title());
        m.put("description", e.description());
        m.put("is_public", e.isPublic());
        m.put("capacity", e.capacity());
        m.put("registration_open", e.registrationOpen());
        m.put("registered_count", e.registered());
        m.put("seats_left", e.capacity() == null ? null : Math.max(0, e.capacity() - e.registered() - e.held()));
        return m;
    }

    private static Map<String, Object> view(Registration r, String displayName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("registration_id", r.registrationId());
        m.put("event_id", r.eventId());
        m.put("status", r.status());
        m.put("registered_at", r.registeredAt().toString());
        m.put("cancelled_at", r.cancelledAt() == null ? null : r.cancelledAt().toString());
        if (displayName != null) {
            m.put("display_name", displayName);
        }
        return m;
    }
}
