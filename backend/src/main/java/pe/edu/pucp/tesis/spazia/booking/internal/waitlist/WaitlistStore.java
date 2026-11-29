package pe.edu.pucp.tesis.spazia.booking.internal.waitlist;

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

/** SQL de la lista de espera de franjas y eventos, en orden de llegada (SPEC-025 §2.3, R8–R13; ix_waitlist_entry_fifo). */
@Component
class WaitlistStore {

    /** Entrada de la lista; {@code eventId} nulo significa que espera la franja {@code [startsAt, endsAt)}. */
    record Entry(UUID entryId, UUID spaceId, UUID userId, UUID eventId, Instant startsAt, Instant endsAt, String status,
                 Instant createdAt, Instant offeredAt, Instant offerExpiresAt, UUID reservationId, UUID registrationId) {
    }

    private static final String ENTRY = """
            SELECT w.waitlist_entry_id, w.space_id, w.app_user_id, w.event_id, lower(w.slot), upper(w.slot), w.status, w.created_at,
                   w.offered_at, w.offer_expires_at, w.reservation_id, w.event_registration_id
              FROM waitlist_entry w
            """;
    private static final String RANGE = "tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)')";

    private final JdbcClient jdbc;

    WaitlistStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Agrega la entrada en espera; {@code false} si la persona ya espera esa franja o ese evento. */
    boolean insert(UUID id, UUID spaceId, UUID userId, UUID eventId, Instant from, Instant to, Instant at) {
        return jdbc.sql("INSERT INTO waitlist_entry (waitlist_entry_id, space_id, app_user_id, event_id, slot, status, created_at) "
                        + "VALUES (:id, :s, :u, :e, CASE WHEN CAST(:a AS timestamptz) IS NULL THEN NULL ELSE " + RANGE
                        + " END, 'waiting', :at) ON CONFLICT DO NOTHING")
                .param("id", id).param("s", spaceId).param("u", userId).param("e", eventId).param("a", utc(from)).param("b", utc(to))
                .param("at", utc(at)).update() == 1;
    }

    Optional<Entry> find(UUID spaceId, UUID entryId, boolean forUpdate) {
        return jdbc.sql(ENTRY + " WHERE w.space_id = ? AND w.waitlist_entry_id = ?" + (forUpdate ? " FOR UPDATE" : ""))
                .param(spaceId).param(entryId).query(WaitlistStore::row).optional();
    }

    /** Lugar en la cola (desde 1) entre quienes esperan el mismo evento o una franja que se cruza. */
    int position(Entry e) {
        return jdbc.sql("SELECT count(*) FROM waitlist_entry w WHERE w.space_id = :s AND w.status = 'waiting' "
                        + "AND (w.event_id = :e OR w.slot && " + RANGE + " AND CAST(:e AS uuid) IS NULL) "
                        + "AND (w.created_at, w.waitlist_entry_id) <= (CAST(:at AS timestamptz), CAST(:id AS uuid))")
                .param("s", e.spaceId()).param("e", e.eventId()).param("a", utc(e.startsAt())).param("b", utc(e.endsAt()))
                .param("at", utc(e.createdAt())).param("id", e.entryId()).query(Integer.class).single();
    }

    /** La franja tiene una reserva, cierre o evento activo. */
    boolean occupied(UUID spaceId, Instant from, Instant to) {
        return exists("SELECT 1 FROM calendar_slot WHERE space_id = :s AND status = 'active' AND slot && " + RANGE, spaceId, from, to);
    }

    /** La franja está ofrecida a alguien. */
    boolean offered(UUID spaceId, Instant from, Instant to) {
        return exists("SELECT 1 FROM waitlist_entry WHERE space_id = :s AND status = 'offered' AND slot && " + RANGE, spaceId, from, to);
    }

    /** La franja quedó libre porque se liberó una reserva por ausencia (DPR-084). */
    boolean releasedByNoShow(UUID spaceId, Instant from, Instant to) {
        return exists("SELECT 1 FROM reservation WHERE space_id = :s AND status = 'released' AND release_reason = 'no_show' "
                + "AND tstzrange(starts_at, ends_at) && " + RANGE, spaceId, from, to);
    }

    private boolean exists(String query, UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("SELECT EXISTS (" + query + ")").param("s", spaceId).param("a", utc(from)).param("b", utc(to))
                .query(Boolean.class).single();
    }

    List<UUID> spacesWaiting() {
        return jdbc.sql("SELECT DISTINCT space_id FROM waitlist_entry WHERE status = 'waiting'").query(UUID.class).list();
    }

    /** Quienes esperan en el espacio, por llegada y solo con la cuenta activa; las filas tomadas por otro se saltan. */
    List<Entry> waiting(UUID spaceId) {
        return jdbc.sql(ENTRY + """
                         JOIN app_user u ON u.app_user_id = w.app_user_id AND u.status = 'active'
                         WHERE w.space_id = ? AND w.status = 'waiting'
                         ORDER BY w.created_at, w.waitlist_entry_id FOR UPDATE OF w SKIP LOCKED
                        """).param(spaceId).query(WaitlistStore::row).list();
    }

    /** Ofertas vencidas, bloqueadas para cerrarlas (ix_waitlist_entry_offer_expiry). */
    List<Entry> dueOffers(Instant now) {
        return jdbc.sql(ENTRY + " WHERE w.status = 'offered' AND w.offer_expires_at <= ? ORDER BY w.offer_expires_at "
                + "FOR UPDATE SKIP LOCKED").param(utc(now)).query(WaitlistStore::row).list();
    }

    /** Cierra las esperas que ya no pueden recibir oferta: franja terminada o evento empezado o anulado. */
    void expireStale(Instant now) {
        jdbc.sql("""
                        UPDATE waitlist_entry w SET status = 'expired'
                         WHERE w.status = 'waiting' AND (upper(w.slot) <= :now OR EXISTS (
                               SELECT 1 FROM event e JOIN calendar_slot c
                                      ON c.space_id = e.space_id AND c.calendar_slot_id = e.calendar_slot_id
                                WHERE e.event_id = w.event_id AND (c.status <> 'active' OR lower(c.slot) <= :now)))
                        """).param("now", utc(now)).update();
    }

    void offer(UUID entryId, Instant at, Instant expiresAt) {
        jdbc.sql("UPDATE waitlist_entry SET status = 'offered', offered_at = ?, offer_expires_at = ? WHERE waitlist_entry_id = ?")
                .param(utc(at)).param(utc(expiresAt)).param(entryId).update();
    }

    /** Cierra la entrada como {@code accepted}, {@code expired} o {@code left}; el vencimiento solo existe mientras está ofrecida. */
    void close(UUID entryId, String status, UUID reservationId, UUID registrationId) {
        jdbc.sql("""
                        UPDATE waitlist_entry SET status = ?, offer_expires_at = NULL, reservation_id = ?, event_registration_id = ?
                         WHERE waitlist_entry_id = ?
                        """).param(status).param(reservationId).param(registrationId).param(entryId).update();
    }

    /** Entradas vigentes del espacio en orden de llegada (para el personal). */
    List<Entry> queue(UUID spaceId, Instant afterTs, UUID afterId, int limit) {
        return jdbc.sql(ENTRY + """
                         WHERE w.space_id = :s AND w.status IN ('waiting', 'offered') AND (CAST(:ts AS timestamptz) IS NULL
                               OR (w.created_at, w.waitlist_entry_id) > (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                         ORDER BY w.created_at, w.waitlist_entry_id LIMIT :limit
                        """).param("s", spaceId).param("ts", utc(afterTs)).param("id", afterId).param("limit", limit)
                .query(WaitlistStore::row).list();
    }

    /** Todas las entradas de la persona, más recientes primero (ix_waitlist_entry_user). */
    List<Entry> mine(UUID userId, Instant afterTs, UUID afterId, int limit) {
        return jdbc.sql(ENTRY + """
                         WHERE w.app_user_id = :u AND (CAST(:ts AS timestamptz) IS NULL
                               OR (w.created_at, w.waitlist_entry_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                         ORDER BY w.created_at DESC, w.waitlist_entry_id DESC LIMIT :limit
                        """).param("u", userId).param("ts", utc(afterTs)).param("id", afterId).param("limit", limit)
                .query(WaitlistStore::row).list();
    }

    private static Entry row(ResultSet rs, int i) throws SQLException {
        return new Entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), instant(rs, 5), instant(rs, 6), rs.getString(7), instant(rs, 8), instant(rs, 9),
                instant(rs, 10), rs.getObject(11, UUID.class), rs.getObject(12, UUID.class));
    }
}
