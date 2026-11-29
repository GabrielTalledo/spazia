package pe.edu.pucp.tesis.spazia.booking.internal.events;

import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.instant;
import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.utc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * SQL de eventos con cupo e inscripciones (SPEC-025 §2.3, FE-10). El cupo se toma con un {@code UPDATE} condicionado que suma y
 * comprueba en la misma sentencia; {@code ck_event_capacity} es la segunda barrera ante la concurrencia (R1, R2).
 */
@Component
public class EventStore {

    /** Evento con su franja y sus contadores. */
    public record EventRow(UUID eventId, UUID spaceId, UUID slotId, Instant startsAt, Instant endsAt, String title, String description,
                           boolean isPublic, Integer capacity, boolean registrationOpen, int registered, int held, String slotStatus) {
    }

    /** Inscripción; {@code displayName} solo se llena para el personal. */
    public record Registration(UUID registrationId, UUID eventId, UUID spaceId, UUID userId, String status, Instant registeredAt,
                               Instant cancelledAt) {
    }

    private static final String EVENT = """
            SELECT e.event_id, e.space_id, e.calendar_slot_id, lower(c.slot), upper(c.slot), e.title, e.description, e.is_public,
                   e.capacity, e.registration_open, e.registered_count, e.held_count, c.status
              FROM event e JOIN calendar_slot c ON c.space_id = e.space_id AND c.calendar_slot_id = e.calendar_slot_id
            """;
    private static final String REGISTRATION = """
            SELECT registration_id, event_id, space_id, app_user_id, status, registered_at, cancelled_at FROM event_registration
            """;

    private final JdbcClient jdbc;

    EventStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<EventRow> find(UUID spaceId, UUID eventId, boolean forUpdate) {
        return jdbc.sql(EVENT + " WHERE e.space_id = ? AND e.event_id = ?" + (forUpdate ? " FOR UPDATE OF e" : ""))
                .param(spaceId).param(eventId).query(EventStore::event).optional();
    }

    List<EventRow> list(UUID spaceId, Instant from, Instant to, boolean publicOnly) {
        return jdbc.sql(EVENT + """
                         WHERE e.space_id = :s AND c.status = 'active' AND (e.is_public OR NOT :p)
                           AND (CAST(:a AS timestamptz) IS NULL OR upper(c.slot) > :a) AND (CAST(:b AS timestamptz) IS NULL OR lower(c.slot) < :b)
                         ORDER BY lower(c.slot), e.event_id LIMIT 500
                        """).param("s", spaceId).param("p", publicOnly).param("a", utc(from)).param("b", utc(to))
                .query(EventStore::event).list();
    }

    void insert(UUID eventId, UUID spaceId, UUID slotId, String title, String description, boolean isPublic, Integer capacity,
                boolean open) {
        jdbc.sql("""
                        INSERT INTO event (event_id, space_id, calendar_slot_id, title, description, is_public, capacity, registration_open)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """).param(eventId).param(spaceId).param(slotId).param(title).param(description).param(isPublic).param(capacity)
                .param(open).update();
    }

    /** Cambia los datos editables; {@code false} si el nuevo cupo queda por debajo de inscritos más retenidos. */
    boolean update(UUID spaceId, UUID eventId, String title, String description, boolean isPublic, Integer capacity, boolean open) {
        return jdbc.sql("""
                        UPDATE event SET title = :t, description = :d, is_public = :p, capacity = :c, registration_open = :o
                         WHERE space_id = :s AND event_id = :e AND (CAST(:c AS integer) IS NULL OR registered_count + held_count <= :c)
                        """).param("t", title).param("d", description).param("p", isPublic).param("c", capacity).param("o", open)
                .param("s", spaceId).param("e", eventId).update() == 1;
    }

    void moveSlot(UUID spaceId, UUID slotId, Instant from, Instant to) {
        jdbc.sql("""
                        UPDATE calendar_slot SET slot = tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)'), updated_at = now()
                         WHERE space_id = :s AND calendar_slot_id = :id
                        """).param("a", utc(from)).param("b", utc(to)).param("s", spaceId).param("id", slotId).update();
    }

    /** Suma un inscrito si la inscripción está abierta y queda cupo (R1); {@code false} si no. */
    boolean takeSeat(UUID spaceId, UUID eventId) {
        return jdbc.sql("""
                        UPDATE event SET registered_count = registered_count + 1
                         WHERE space_id = ? AND event_id = ? AND registration_open
                           AND (capacity IS NULL OR registered_count + held_count < capacity)
                        """).param(spaceId).param(eventId).update() == 1;
    }

    /** Retiene un asiento para una oferta de la lista de espera (SPEC-025 §2.3); {@code false} si no queda cupo. */
    public boolean holdSeat(UUID spaceId, UUID eventId) {
        return jdbc.sql("""
                        UPDATE event SET held_count = held_count + 1
                         WHERE space_id = ? AND event_id = ? AND capacity IS NOT NULL AND registered_count + held_count < capacity
                        """).param(spaceId).param(eventId).update() == 1;
    }

    /** Devuelve un asiento retenido (oferta vencida o abandonada). */
    public void dropHold(UUID spaceId, UUID eventId) {
        jdbc.sql("UPDATE event SET held_count = held_count - 1 WHERE space_id = ? AND event_id = ? AND held_count > 0")
                .param(spaceId).param(eventId).update();
    }

    /** Convierte un asiento retenido en inscripción (R13): no cambia la suma, nunca excede el cupo. */
    public void promoteHold(UUID spaceId, UUID eventId) {
        jdbc.sql("""
                        UPDATE event SET held_count = held_count - 1, registered_count = registered_count + 1
                         WHERE space_id = ? AND event_id = ? AND held_count > 0
                        """).param(spaceId).param(eventId).update();
    }

    void freeSeat(UUID spaceId, UUID eventId) {
        jdbc.sql("UPDATE event SET registered_count = registered_count - 1 WHERE space_id = ? AND event_id = ? AND registered_count > 0")
                .param(spaceId).param(eventId).update();
    }

    /** Inserta la inscripción; {@code false} si la persona ya tiene una vigente (uq_event_registration_active). */
    public boolean insertRegistration(UUID id, UUID eventId, UUID spaceId, UUID userId, Instant at) {
        return jdbc.sql("""
                        INSERT INTO event_registration (registration_id, event_id, space_id, app_user_id, status, registered_at)
                        VALUES (?, ?, ?, ?, 'registered', ?) ON CONFLICT DO NOTHING
                        """).param(id).param(eventId).param(spaceId).param(userId).param(utc(at)).update() == 1;
    }

    boolean hasActive(UUID eventId, UUID userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM event_registration WHERE event_id = ? AND app_user_id = ? AND status = 'registered')")
                .param(eventId).param(userId).query(Boolean.class).single();
    }

    Optional<Registration> registration(UUID spaceId, UUID eventId, UUID registrationId, boolean forUpdate) {
        return jdbc.sql(REGISTRATION + " WHERE space_id = ? AND event_id = ? AND registration_id = ?" + (forUpdate ? " FOR UPDATE" : ""))
                .param(spaceId).param(eventId).param(registrationId).query(EventStore::registration).optional();
    }

    public Optional<Registration> registration(UUID registrationId) {
        return jdbc.sql(REGISTRATION + " WHERE registration_id = ?").param(registrationId).query(EventStore::registration).optional();
    }

    void cancelRegistration(UUID registrationId, Instant at) {
        jdbc.sql("UPDATE event_registration SET status = 'cancelled', cancelled_at = ? WHERE registration_id = ?")
                .param(utc(at)).param(registrationId).update();
    }

    /** Inscripciones de un evento en orden de llegada (ix_event_registration_event) o de una persona, más recientes primero. */
    List<Registration> page(UUID eventId, UUID userId, Instant afterTs, UUID afterId, int limit) {
        String order = eventId != null ? "(registered_at, registration_id) > (CAST(:ts AS timestamptz), CAST(:id AS uuid))"
                : "(registered_at, registration_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid))";
        String sort = eventId != null ? "registered_at, registration_id" : "registered_at DESC, registration_id DESC";
        return jdbc.sql(REGISTRATION + " WHERE " + (eventId != null ? "event_id = :e" : "app_user_id = :u")
                        + " AND (CAST(:ts AS timestamptz) IS NULL OR " + order + ") ORDER BY " + sort + " LIMIT :limit")
                .param("e", eventId).param("u", userId).param("ts", utc(afterTs)).param("id", afterId).param("limit", limit)
                .query(EventStore::registration).list();
    }

    private static EventRow event(ResultSet rs, int i) throws SQLException {
        return new EventRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), instant(rs, 4),
                instant(rs, 5), rs.getString(6), rs.getString(7), rs.getBoolean(8), (Integer) rs.getObject(9), rs.getBoolean(10),
                rs.getInt(11), rs.getInt(12), rs.getString(13));
    }

    private static Registration registration(ResultSet rs, int i) throws SQLException {
        return new Registration(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getString(5), instant(rs, 6), instant(rs, 7));
    }
}
