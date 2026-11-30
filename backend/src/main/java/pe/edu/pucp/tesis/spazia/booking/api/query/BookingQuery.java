package pe.edu.pucp.tesis.spazia.booking.api.query;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/** Disponibilidad, reservas propias, eventos y cierres para el asistente (T-03, T-04, T-07). La autorización la aplica quien llama. */
@Component
public class BookingQuery {

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;

    BookingQuery(JdbcClient jdbc, SpaceDirectory spaces) {
        this.jdbc = jdbc;
        this.spaces = spaces;
    }

    /** Franja con estado outside_hours, closed, event, reserved o free. */
    public record Slot(Instant start, Instant end, String state) {
    }

    private record Busy(Instant from, Instant to, String kind) {
    }

    public List<Slot> availability(UUID spaceId, LocalDate date) {
        SpaceProfile profile = spaces.profile(spaceId).orElse(null);
        if (profile == null) {
            return List.of();
        }
        ZoneId zone = profile.timezone();
        int minutes = jdbc.sql("SELECT slot_minutes FROM booking_policy WHERE space_id = ?").param(spaceId)
                .query(Integer.class).optional().orElse(60);
        Instant from = date.atStartOfDay(zone).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(zone).toInstant();
        List<Busy> busy = jdbc.sql("""
                        SELECT lower(slot), upper(slot), kind FROM calendar_slot
                        WHERE space_id = ? AND status = 'active' AND slot && tstzrange(?, ?)""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> new Busy(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant(), rs.getString(3))).list();
        List<Slot> out = new ArrayList<>();
        Duration step = Duration.ofMinutes(minutes);
        for (Instant s = from; s.isBefore(to); s = s.plus(step)) {
            Instant end = s.plus(step);
            out.add(new Slot(s, end, profile.openingHours().isOpen(s, zone) ? stateOf(busy, s, end) : "outside_hours"));
        }
        return out;
    }

    private static String stateOf(List<Busy> busy, Instant start, Instant end) {
        String state = "free";
        for (Busy b : busy) {
            if (b.from().isBefore(end) && b.to().isAfter(start) && !state.equals("closed")) {
                state = b.kind().equals("closure") ? "closed" : b.kind().equals("event") ? "event" : "reserved";
            }
        }
        return state;
    }

    /** Reservas del propio usuario en el rango, sin datos de terceros. */
    public List<Map<String, Object>> myReservations(UUID userId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT r.space_id, s.name, r.status, r.starts_at, r.ends_at, r.party_size, r.reservation_id
                        FROM reservation r JOIN space s ON s.space_id = r.space_id
                        WHERE r.app_user_id = ? AND r.starts_at >= ? AND r.starts_at < ? ORDER BY r.starts_at LIMIT 50""")
                .param(userId).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("space_id", rs.getString(1));
                    m.put("space_name", rs.getString(2));
                    m.put("status", rs.getString(3));
                    m.put("starts_at", rs.getTimestamp(4).toInstant().toString());
                    m.put("ends_at", rs.getTimestamp(5).toInstant().toString());
                    m.put("party_size", rs.getObject(6));
                    m.put("reservation_id", rs.getString(7));
                    return m;
                }).list();
    }

    /** Eventos del rango; con {@code publicOnly} solo los públicos (rol user). */
    public List<Map<String, Object>> events(UUID spaceId, Instant from, Instant to, boolean publicOnly) {
        return jdbc.sql("""
                        SELECT lower(c.slot), upper(c.slot), e.title, e.description, e.is_public
                        FROM event e JOIN calendar_slot c ON c.calendar_slot_id = e.calendar_slot_id AND c.space_id = e.space_id
                        WHERE e.space_id = ? AND c.status = 'active' AND c.slot && tstzrange(?, ?) AND (e.is_public OR NOT ?)
                        ORDER BY 1 LIMIT 50""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to)).param(publicOnly)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("starts_at", rs.getTimestamp(1).toInstant().toString());
                    m.put("ends_at", rs.getTimestamp(2).toInstant().toString());
                    m.put("title", rs.getString(3));
                    m.put("description", rs.getString(4));
                    m.put("is_public", rs.getBoolean(5));
                    return m;
                }).list();
    }

    public List<Map<String, Object>> closures(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT lower(c.slot), upper(c.slot), x.reason, x.description
                        FROM closure x JOIN calendar_slot c ON c.calendar_slot_id = x.calendar_slot_id AND c.space_id = x.space_id
                        WHERE x.space_id = ? AND c.status = 'active' AND c.slot && tstzrange(?, ?) ORDER BY 1 LIMIT 50""")
                .param(spaceId).param(Timestamp.from(from)).param(Timestamp.from(to))
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("starts_at", rs.getTimestamp(1).toInstant().toString());
                    m.put("ends_at", rs.getTimestamp(2).toInstant().toString());
                    m.put("reason", rs.getString(3));
                    m.put("description", rs.getString(4));
                    return m;
                }).list();
    }
}
