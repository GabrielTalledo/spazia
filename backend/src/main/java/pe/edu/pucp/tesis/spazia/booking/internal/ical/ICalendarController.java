package pe.edu.pucp.tesis.spazia.booking.internal.ical;

import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.instant;
import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.utc;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;

/**
 * Exportación a iCalendar (FE-11, R19, R20): las reservas propias vigentes y, por espacio, solo eventos públicos y cierres, sin datos
 * de personas (INV-05).
 */
@RestController
class ICalendarController {

    private static final int LIMIT = 500;

    private final JdbcClient jdbc;
    private final BookingAccess access;
    private final Clock clock;

    ICalendarController(JdbcClient jdbc, BookingAccess access, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    @GetMapping("/api/v1/me/reservations.ics")
    ResponseEntity<String> mine() {
        Caller caller = access.requireCaller();
        Instant now = clock.instant();
        List<ICalendar.Entry> entries = jdbc.sql("""
                        SELECT r.reservation_id, r.starts_at, r.ends_at, s.name FROM reservation r JOIN space s ON s.space_id = r.space_id
                         WHERE r.app_user_id = ? AND r.status = 'confirmed' AND r.ends_at > ? ORDER BY r.starts_at LIMIT ?
                        """).param(caller.userId()).param(utc(now)).param(LIMIT)
                .query((rs, i) -> new ICalendar.Entry(rs.getObject(1, UUID.class) + "@spazia", instant(rs, 2), instant(rs, 3),
                        "Reserva en " + rs.getString(4), null, rs.getString(4)))
                .list();
        return file("reservas.ics", now, entries);
    }

    @GetMapping("/api/v1/spaces/{space_id}/events.ics")
    ResponseEntity<String> events(@PathVariable("space_id") UUID spaceId) {
        access.require(spaceId, BookingAccess.ALL);
        Instant now = clock.instant();
        List<ICalendar.Entry> entries = jdbc.sql("""
                        SELECT COALESCE(e.event_id, k.closure_id), lower(c.slot), upper(c.slot),
                               COALESCE(e.title, CASE k.reason WHEN 'maintenance' THEN 'Cierre por mantenimiento' ELSE 'Cierre del espacio' END),
                               e.description, s.name
                          FROM calendar_slot c
                          JOIN space s ON s.space_id = c.space_id
                          LEFT JOIN event e ON e.space_id = c.space_id AND e.calendar_slot_id = c.calendar_slot_id AND e.is_public
                          LEFT JOIN closure k ON k.space_id = c.space_id AND k.calendar_slot_id = c.calendar_slot_id
                         WHERE c.space_id = ? AND c.status = 'active' AND upper(c.slot) > ?
                           AND (e.event_id IS NOT NULL OR k.closure_id IS NOT NULL)
                         ORDER BY lower(c.slot) LIMIT ?
                        """).param(spaceId).param(utc(now)).param(LIMIT)
                .query((rs, i) -> new ICalendar.Entry(rs.getObject(1, UUID.class) + "@spazia", instant(rs, 2), instant(rs, 3),
                        rs.getString(4), rs.getString(5), rs.getString(6)))
                .list();
        return file("eventos.ics", now, entries);
    }

    private static ResponseEntity<String> file(String name, Instant now, List<ICalendar.Entry> entries) {
        ICalendar calendar = new ICalendar(now);
        entries.forEach(calendar::add);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, "text/calendar; charset=UTF-8")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .body(calendar.finish());
    }
}
