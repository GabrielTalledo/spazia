package pe.edu.pucp.tesis.spazia.reporting.internal.indicators;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Rutas de reservas en reportes (FE-111, FE-12, DLT-036): la persona usuaria ve sus propias reservas y sin indicadores; reserva
 * frente a uso y el resumen semanal son del personal del alcance.
 */
@RestController
class ReservationReportController {

    private static final Duration DEFAULT_RANGE = Duration.ofDays(28);
    private static final Duration MAX_RANGE = Duration.ofDays(366);
    private static final List<String> BOOKING_CODES = List.of("IND-13", "IND-14", "IND-15", "IND-16", "IND-17");

    private final ReportingAccess access;
    private final ReservationReportService service;
    private final IndicatorService indicators;
    private final SpaceDirectory spaces;
    private final Clock clock;

    ReservationReportController(ReportingAccess access, ReservationReportService service, IndicatorService indicators,
                                SpaceDirectory spaces, Clock clock) {
        this.access = access;
        this.service = service;
        this.indicators = indicators;
        this.spaces = spaces;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/reservation-stats")
    ResponseEntity<?> stats(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                            @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        ReportingAccess.Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.ALL, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_RANGE);
        if (!range.valid()) {
            return access.invalid(request, range.issues());
        }
        ZoneId zone = spaces.timezone(spaceId);
        List<ReservationReportService.Booking> list = service.bookings(spaceId, range.from(), range.to(), caller.user() ? caller.userId() : null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("space_id", spaceId);
        body.put("from", range.from());
        body.put("to", range.to());
        body.put("total", list.size());
        body.put("by_state", ReservationReportService.byState(list));
        body.put("indicators", caller.user() ? List.of() : indicators.daily(spaceId, range.from(), range.to(), BOOKING_CODES).stream()
                .map(IndicatorController::value).toList());
        body.put("by_weekday", ReservationReportService.byWeekday(list, zone).entrySet().stream()
                .map(e -> Map.of("weekday", e.getKey(), "count", e.getValue())).toList());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/spaces/{space_id}/reservation-usage")
    ResponseEntity<?> usage(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                            @RequestParam(name = "to", required = false) String to,
                            @RequestParam(name = "cursor", required = false) String cursor,
                            @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_RANGE);
        List<FieldIssue> issues = new ArrayList<>(range.issues());
        int size = limit == null ? 50 : limit;
        if (size < 1 || size > 100) {
            issues.add(new FieldIssue("limit", "El límite debe estar entre 1 y 100."));
        }
        Cursor after = null;
        try {
            after = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("cursor", "El cursor no es válido; vuelve a la primera página."));
        }
        if (!issues.isEmpty()) {
            return access.invalid(request, issues);
        }
        List<ReservationReportService.Usage> page = service.usage(spaceId, range.from(), range.to(), after, size + 1);
        boolean more = page.size() > size;
        List<ReservationReportService.Usage> items = more ? page.subList(0, size) : page;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items.stream().map(ReservationReportController::usageView).toList());
        ReservationReportService.Booking last = items.isEmpty() ? null : items.get(items.size() - 1).booking();
        body.put("next_cursor", more ? new Cursor(last.start(), last.id()).encode() : null);
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/v1/spaces/{space_id}/reservation-usage/weekly")
    ResponseEntity<?> weekly(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.checkSpace(spaceId, ReportingAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Ranges.Range range = Ranges.parse(from, to, clock.instant(), DEFAULT_RANGE, MAX_RANGE);
        if (!range.valid()) {
            return access.invalid(request, range.issues());
        }
        return ResponseEntity.ok(service.weekly(spaceId, range.from(), range.to(), spaces.timezone(spaceId)).stream().map(w -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("week_start", w.weekStart());
            m.put("reserved_hours", w.reservedHours());
            m.put("used_hours", w.usedHours());
            m.put("no_show_count", w.noShowCount());
            m.put("occupancy_during_reservation_p50", w.occupancyP50());
            return m;
        }).toList());
    }

    private static Map<String, Object> usageView(ReservationReportService.Usage u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reservation_id", u.booking().id());
        m.put("starts_at", u.booking().start());
        m.put("ends_at", u.booking().end());
        m.put("state", u.booking().status());
        m.put("declared_people", u.booking().partySize());
        m.put("measured_people_p50", u.p50());
        m.put("measured_people_max", u.max());
        m.put("coverage", u.coverage());
        return m;
    }
}
