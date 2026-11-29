package pe.edu.pucp.tesis.spazia.booking.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.booking.internal.BookingAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Calendario de un espacio en {@code [from, to)} de hasta 62 días (R21, DLT-037): reservas, cierres y eventos. Una reserva ajena solo
 * aparece como ocupada, sin titular ni identificador, y un evento privado tampoco se describe al rol {@code user} (INV-05).
 */
@RestController
class SpaceCalendarController {

    private static final Duration MAX_RANGE = Duration.ofDays(62);

    private final JdbcClient jdbc;
    private final BookingAccess access;

    SpaceCalendarController(JdbcClient jdbc, BookingAccess access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @GetMapping("/api/v1/spaces/{space_id}/calendar")
    Map<String, Object> calendar(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "from", required = false) String from,
                                 @RequestParam(name = "to", required = false) String to) {
        Caller caller = access.require(spaceId, BookingAccess.ALL);
        List<FieldIssue> issues = new ArrayList<>();
        Instant start = BookingViews.instant(from, "from", issues);
        Instant end = BookingViews.instant(to, "to", issues);
        if (start == null || end == null || !start.isBefore(end)) {
            throw new BookingException(400, "range_invalid", "Indica un inicio y un fin posterior.", issues);
        }
        if (Duration.between(start, end).compareTo(MAX_RANGE) > 0) {
            throw new BookingException(400, "range_too_long", "El calendario muestra hasta 62 días a la vez.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", start.toString());
        out.put("to", end.toString());
        out.put("items", items(spaceId, caller, start, end));
        return out;
    }

    private List<Map<String, Object>> items(UUID spaceId, Caller caller, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT c.kind, lower(c.slot), upper(c.slot), r.reservation_id, r.app_user_id, e.event_id, e.title, e.is_public,
                               k.reason
                          FROM calendar_slot c
                          LEFT JOIN reservation r ON r.space_id = c.space_id AND r.calendar_slot_id = c.calendar_slot_id
                          LEFT JOIN event e ON e.space_id = c.space_id AND e.calendar_slot_id = c.calendar_slot_id
                          LEFT JOIN closure k ON k.space_id = c.space_id AND k.calendar_slot_id = c.calendar_slot_id
                         WHERE c.space_id = :s AND c.status = 'active'
                           AND c.slot && tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)')
                         ORDER BY lower(c.slot), c.calendar_slot_id
                        """).param("s", spaceId).param("a", BookingStore.utc(from)).param("b", BookingStore.utc(to))
                .query((rs, i) -> item(rs, caller)).list();
    }

    private static Map<String, Object> item(ResultSet rs, Caller caller) throws SQLException {
        String kind = rs.getString(1);
        boolean mine = "reservation".equals(kind) && caller.userId().equals(rs.getObject(5, UUID.class));
        boolean visibleEvent = "event".equals(kind) && (rs.getBoolean(8) || !"user".equals(caller.role()));
        String title = visibleEvent ? rs.getString(7) : null;
        if ("closure".equals(kind)) {
            title = "maintenance".equals(rs.getString(9)) ? "Cierre por mantenimiento" : "Cierre del espacio";
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("starts_at", BookingStore.instant(rs, 2).toString());
        m.put("ends_at", BookingStore.instant(rs, 3).toString());
        m.put("title", title);
        m.put("mine", mine);
        m.put("busy", !mine);
        m.put("reservation_id", mine ? rs.getObject(4, UUID.class) : null);
        m.put("event_id", visibleEvent ? rs.getObject(6, UUID.class) : null);
        return m;
    }
}
