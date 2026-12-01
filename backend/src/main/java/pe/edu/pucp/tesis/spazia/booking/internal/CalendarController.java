package pe.edu.pucp.tesis.spazia.booking.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.JsonNode;

/**
 * Política, disponibilidad y cierres del espacio (FE-01, FE-08, FE-09, FE-22): lectura para todos los roles y escritura para el
 * personal con alcance sobre el espacio (INV-05). La política se valida en el servidor; un mantenimiento es un cierre con
 * {@code reason = maintenance}.
 */
@RestController
class CalendarController {

    private final BookingStore store;
    private final AvailabilityService availability;
    private final ClosureService closures;
    private final BookingAccess access;
    private final SpaceDirectory spaces;
    private final AuditTrail audit;
    private final Clock clock;

    CalendarController(BookingStore store, AvailabilityService availability, ClosureService closures, BookingAccess access,
                       SpaceDirectory spaces, AuditTrail audit, Clock clock) {
        this.store = store;
        this.availability = availability;
        this.closures = closures;
        this.access = access;
        this.spaces = spaces;
        this.audit = audit;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/booking-policy")
    ResponseEntity<?> getPolicy(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.ALL, request);
        return denied.isPresent() ? denied.get() : ResponseEntity.ok(BookingViews.policy(store.policy(spaceId)));
    }

    @PutMapping("/api/v1/spaces/{space_id}/booking-policy")
    ResponseEntity<?> setPolicy(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Policy current = store.policy(spaceId);
        List<FieldIssue> issues = new ArrayList<>();
        Policy next = new Policy(number(body, "slot_minutes", true, current.slotMinutes(), issues),
                number(body, "min_minutes", true, current.minMinutes(), issues), number(body, "max_minutes", true, current.maxMinutes(), issues),
                number(body, "max_advance_days", true, current.maxAdvanceDays(), issues),
                number(body, "max_active_per_user", true, current.maxActivePerUser(), issues),
                number(body, "cancel_deadline_minutes", true, current.cancelDeadlineMinutes(), issues),
                number(body, "no_show_release_minutes", true, current.noShowReleaseMinutes(), issues),
                body.path("waitlist_enabled").isBoolean() ? body.path("waitlist_enabled").asBoolean() : missing("waitlist_enabled", issues),
                number(body, "max_per_day_per_user", false, current.maxPerDayPerUser(), issues),
                body.path("check_in_required").isBoolean() ? body.path("check_in_required").asBoolean() : current.checkInRequired(),
                number(body, "waitlist_offer_minutes", false, current.waitlistOfferMinutes(), issues));
        if (issues.isEmpty()) {
            issues.addAll(next.issues());
        }
        if (!issues.isEmpty()) {
            return access.badRequest(request, issues);
        }
        store.savePolicy(spaceId, next);
        Map<String, Object> detail = new LinkedHashMap<>(BookingViews.policy(next));
        audit.user("booking_policy.set", "space", spaceId, spaceId, access.caller().userId(), detail);
        return ResponseEntity.ok(BookingViews.policy(next));
    }

    @GetMapping("/api/v1/spaces/{space_id}/availability")
    ResponseEntity<?> getAvailability(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "date", required = false) String date,
                                      HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        LocalDate day;
        try {
            day = date == null ? LocalDate.now(clock.withZone(spaces.timezone(spaceId))) : LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return access.badRequest(request, List.of(new FieldIssue("date", "Usa el formato AAAA-MM-DD.")));
        }
        var slots = availability.day(spaceId, day);
        if (slots.isEmpty()) {
            return access.problem(request, new BookingException(404, null, null));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("space_id", spaceId);
        out.put("date", day.toString());
        out.put("slots", slots.get().stream().map(BookingViews::slot).toList());
        out.put("current", availability.current(spaceId).stream().map(BookingViews::current).toList());
        return ResponseEntity.ok(out);
    }

    @GetMapping("/api/v1/spaces/{space_id}/closures")
    ResponseEntity<?> listClosures(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                                   @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        var start = BookingViews.instant(from, "from", issues);
        var end = BookingViews.instant(to, "to", issues);
        if (!issues.isEmpty()) {
            return access.badRequest(request, issues);
        }
        return ResponseEntity.ok(closures.list(spaceId, start, end).stream().map(BookingViews::closure).toList());
    }

    @PostMapping("/api/v1/spaces/{space_id}/closures")
    ResponseEntity<?> createClosure(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = new ArrayList<>();
        var from = BookingViews.instant(body.path("starts_at").isString() ? body.path("starts_at").asString() : null, "starts_at", issues);
        var to = BookingViews.instant(body.path("ends_at").isString() ? body.path("ends_at").asString() : null, "ends_at", issues);
        try {
            var created = closures.create(spaceId, access.caller().userId(), from, to,
                    body.path("reason").isString() ? body.path("reason").asString() : null,
                    body.path("description").isString() ? body.path("description").asString() : null,
                    body.path("notify_affected").asBoolean(false));
            return ResponseEntity.status(201).body(BookingViews.closure(created));
        } catch (BookingException e) {
            return access.problem(request, issues.isEmpty() ? e : new BookingException(400, null, null, issues));
        }
    }

    @DeleteMapping("/api/v1/spaces/{space_id}/closures/{closure_id}")
    ResponseEntity<?> cancelClosure(@PathVariable("space_id") UUID spaceId, @PathVariable("closure_id") UUID closureId,
                                    HttpServletRequest request) {
        var denied = access.check(spaceId, BookingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return closures.cancel(spaceId, closureId, access.caller().userId()) ? ResponseEntity.noContent().build()
                : access.problem(request, new BookingException(404, null, null));
    }

    private static int number(JsonNode body, String field, boolean required, int fallback, List<FieldIssue> issues) {
        JsonNode n = body.path(field);
        if (n.isInt()) {
            return n.asInt();
        }
        if (n.isMissingNode() && !required) {
            return fallback;
        }
        issues.add(new FieldIssue(field, "Indica un número entero."));
        return fallback;
    }

    private static boolean missing(String field, List<FieldIssue> issues) {
        issues.add(new FieldIssue(field, "Indica si la lista de espera está activa."));
        return false;
    }
}
