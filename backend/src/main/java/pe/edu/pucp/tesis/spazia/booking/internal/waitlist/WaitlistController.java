package pe.edu.pucp.tesis.spazia.booking.internal.waitlist;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingRateLimit;
import pe.edu.pucp.tesis.spazia.booking.internal.Paging;
import pe.edu.pucp.tesis.spazia.booking.internal.RequestFields;
import pe.edu.pucp.tesis.spazia.booking.internal.waitlist.WaitlistStore.Entry;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;

/** Rutas de la lista de espera (FE-05): cada persona gestiona lo suyo y el personal ve la cola vigente del espacio. */
@RestController
class WaitlistController {

    private static final String WAITLIST = "/api/v1/spaces/{space_id}/waitlist";

    private final WaitlistService service;
    private final WaitlistStore store;
    private final BookingAccess access;
    private final BookingRateLimit limits;

    WaitlistController(WaitlistService service, WaitlistStore store, BookingAccess access, BookingRateLimit limits) {
        this.service = service;
        this.store = store;
        this.access = access;
        this.limits = limits;
    }

    @PostMapping(WAITLIST)
    ResponseEntity<?> join(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        RequestFields f = new RequestFields(body);
        Entry entry;
        if (body.has("event_id")) {
            UUID eventId = uuid(body.path("event_id"));
            if (eventId == null || body.has("starts_at") || body.has("ends_at")) {
                f.reject("event_id", "Indica un evento o un horario, no ambos.");
            }
            f.check();
            entry = service.joinEvent(spaceId, caller.userId(), eventId, !"user".equals(caller.role()));
        } else {
            Instant from = f.instant("starts_at", null);
            Instant to = f.instant("ends_at", null);
            f.check();
            entry = service.joinSlot(spaceId, caller.userId(), from, to);
        }
        return ResponseEntity.status(201).body(view(entry));
    }

    @GetMapping(WAITLIST)
    Map<String, Object> queue(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "cursor", required = false) String cursor,
                              @RequestParam(name = "limit", required = false) Integer limit) {
        access.require(spaceId, BookingAccess.STAFF);
        Paging paging = Paging.of(cursor, limit);
        return page(paging, store.queue(spaceId, paging.afterTs(), paging.afterId(), paging.fetch()));
    }

    @GetMapping("/api/v1/me/waitlist")
    Map<String, Object> mine(@RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "limit", required = false) Integer limit) {
        Caller caller = access.requireCaller();
        Paging paging = Paging.of(cursor, limit);
        return page(paging, store.mine(caller.userId(), paging.afterTs(), paging.afterId(), paging.fetch()));
    }

    @PostMapping(WAITLIST + "/{waitlist_entry_id}/accept")
    Map<String, Object> accept(@PathVariable("space_id") UUID spaceId, @PathVariable("waitlist_entry_id") UUID entryId) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        limits.check(BookingRateLimit.Action.OFFER_ACCEPT, caller.userId());
        return view(service.accept(spaceId, entryId, caller.userId()));
    }

    @PostMapping(WAITLIST + "/{waitlist_entry_id}/leave")
    Map<String, Object> leave(@PathVariable("space_id") UUID spaceId, @PathVariable("waitlist_entry_id") UUID entryId) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        return view(service.leave(spaceId, entryId, caller.userId()));
    }

    private static UUID uuid(JsonNode n) {
        try {
            return n.isString() ? UUID.fromString(n.asString()) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Map<String, Object> page(Paging paging, List<Entry> rows) {
        return paging.page(rows, this::view, e -> new Cursor(e.createdAt(), e.entryId()));
    }

    private Map<String, Object> view(Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("waitlist_entry_id", e.entryId());
        m.put("space_id", e.spaceId());
        m.put("event_id", e.eventId());
        m.put("starts_at", text(e.startsAt()));
        m.put("ends_at", text(e.endsAt()));
        m.put("status", e.status());
        m.put("position", "waiting".equals(e.status()) ? store.position(e) : null);
        m.put("offered_at", text(e.offeredAt()));
        m.put("offer_expires_at", text(e.offerExpiresAt()));
        m.put("reservation_id", e.reservationId());
        m.put("event_registration_id", e.registrationId());
        m.put("created_at", text(e.createdAt()));
        return m;
    }

    private static String text(Instant t) {
        return t == null ? null : t.toString();
    }
}
