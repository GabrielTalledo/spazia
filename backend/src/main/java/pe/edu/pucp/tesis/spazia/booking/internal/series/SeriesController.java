package pe.edu.pucp.tesis.spazia.booking.internal.series;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingException;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingRateLimit;
import pe.edu.pucp.tesis.spazia.booking.internal.Paging;
import pe.edu.pucp.tesis.spazia.booking.internal.RequestFields;
import pe.edu.pucp.tesis.spazia.booking.internal.series.SeriesStore.Occurrence;
import pe.edu.pucp.tesis.spazia.booking.internal.series.SeriesStore.Series;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de las reservas recurrentes (R5–R7): crear y cancelar son del titular; el personal del espacio puede verlas. Lo ajeno
 * responde 404 (DLT-037).
 */
@RestController
class SeriesController {

    private static final String SERIES = "/api/v1/spaces/{space_id}/reservation-series";

    private final SeriesService service;
    private final SeriesStore store;
    private final BookingAccess access;
    private final BookingRateLimit limits;

    SeriesController(SeriesService service, SeriesStore store, BookingAccess access, BookingRateLimit limits) {
        this.service = service;
        this.store = store;
        this.access = access;
        this.limits = limits;
    }

    @PostMapping(SERIES)
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        limits.check(BookingRateLimit.Action.SERIES_WRITE, caller.userId());
        Series series = service.create(spaceId, caller.userId(), rule(body));
        List<Occurrence> all = store.occurrences(series.seriesId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("series", view(series, all));
        out.put("created", byStatus(all, "created"));
        out.put("conflicts", byStatus(all, "conflict"));
        out.put("pending", byStatus(all, "pending"));
        return ResponseEntity.status(201).body(out);
    }

    @GetMapping(SERIES + "/{series_id}")
    Map<String, Object> get(@PathVariable("space_id") UUID spaceId, @PathVariable("series_id") UUID seriesId) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        Series series = store.find(spaceId, seriesId, false)
                .filter(s -> !"user".equals(caller.role()) || s.userId().equals(caller.userId()))
                .orElseThrow(() -> new BookingException(404, null, null));
        return view(series, store.occurrences(seriesId));
    }

    @PostMapping(SERIES + "/{series_id}/cancel")
    Map<String, Object> cancel(@PathVariable("space_id") UUID spaceId, @PathVariable("series_id") UUID seriesId) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        limits.check(BookingRateLimit.Action.SERIES_WRITE, caller.userId());
        SeriesService.Cancellation result = service.cancel(spaceId, seriesId, caller.userId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cancelled", result.cancelled().stream().map(SeriesController::view).toList());
        out.put("kept", result.kept().stream()
                .map(k -> Map.of("occurrence", view(k.occurrence()), "reason", k.reason())).toList());
        return out;
    }

    @GetMapping("/api/v1/me/reservation-series")
    Map<String, Object> mine(@RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "limit", required = false) Integer limit) {
        Caller caller = access.requireCaller();
        Paging paging = Paging.of(cursor, limit);
        List<Series> rows = store.page(caller.userId(), paging.afterTs(), paging.afterId(), paging.fetch());
        return paging.page(rows, s -> view(s, store.occurrences(s.seriesId())), s -> new Cursor(s.createdAt(), s.seriesId()));
    }

    /** Cuerpo de {@code ReservationSeriesCreate}; 400 {@code series_rule_invalid} con un error por campo. */
    private static SeriesRule rule(JsonNode body) {
        RequestFields f = new RequestFields(body);
        Set<Integer> days = new LinkedHashSet<>();
        JsonNode list = body.path("by_weekday");
        boolean valid = list.isArray() && !list.isEmpty();
        for (JsonNode d : list) {
            valid &= d.isInt() && d.asInt() >= 1 && d.asInt() <= 7 && days.add(d.asInt());
        }
        if (!valid) {
            f.reject("by_weekday", "Elige uno o más días de la semana, sin repetirlos.");
        }
        int interval = f.integer("interval_weeks", null, 1, 4);
        int duration = f.integer("duration_minutes", null, 1, 1440);
        LocalTime start = parsed(f, body, "start_time", "Usa el formato HH:MM.",
                text -> text.length() == 5 ? LocalTime.parse(text) : null);
        LocalDate first = parsed(f, body, "first_date", "Usa el formato AAAA-MM-DD.", LocalDate::parse);
        LocalDate until = parsed(f, body, "until_date", "Usa el formato AAAA-MM-DD.", LocalDate::parse);
        if (first != null && until != null && until.isBefore(first)) {
            f.reject("until_date", "La fecha final no puede ser anterior a la inicial.");
        }
        Integer party = body.has("party_size") ? f.integer("party_size", null, 1, 10_000) : null;
        try {
            f.check();
        } catch (BookingException e) {
            throw new BookingException(400, "series_rule_invalid", "Revisa los datos de la reserva recurrente.", e.errors());
        }
        return new SeriesRule(days, interval, start, duration, first, until, party);
    }

    private static <T> T parsed(RequestFields f, JsonNode body, String field, String message, Function<String, T> parser) {
        JsonNode n = body.path(field);
        T value = null;
        try {
            value = n.isString() ? parser.apply(n.asString()) : null;
        } catch (DateTimeParseException e) {
            value = null;
        }
        if (value == null) {
            f.reject(field, message);
        }
        return value;
    }

    private static List<Map<String, Object>> byStatus(List<Occurrence> all, String status) {
        return all.stream().filter(o -> status.equals(o.status())).map(SeriesController::view).toList();
    }

    private static Map<String, Object> view(Series s, List<Occurrence> occurrences) {
        SeriesRule r = s.rule();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("series_id", s.seriesId());
        m.put("space_id", s.spaceId());
        m.put("by_weekday", r.byWeekday());
        m.put("interval_weeks", r.intervalWeeks());
        m.put("start_time", r.startTime().toString());
        m.put("duration_minutes", r.durationMinutes());
        m.put("first_date", r.firstDate().toString());
        m.put("until_date", r.untilDate().toString());
        m.put("party_size", r.partySize());
        m.put("status", s.status());
        m.put("occurrences", occurrences.stream().map(SeriesController::view).toList());
        return m;
    }

    private static Map<String, Object> view(Occurrence o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("occurs_on", o.occursOn().toString());
        m.put("starts_at", o.startsAt().toString());
        m.put("ends_at", o.endsAt().toString());
        m.put("status", o.status());
        m.put("reservation_id", o.reservationId());
        m.put("conflict_code", o.conflictCode());
        return m;
    }
}
