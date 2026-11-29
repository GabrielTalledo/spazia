package pe.edu.pucp.tesis.spazia.booking.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Acceso SQL de reservas y política (data-model §3.5). La franja única {@code calendar_slot} se inserta con {@code ON CONFLICT DO
 * NOTHING}: el {@code EXCLUDE} decide quién gana bajo concurrencia sin abortar la transacción (INV-04, AP-11).
 */
@Component
public class BookingStore {

    /** Reserva con el nombre del espacio, tal como la devuelve la API. */
    public record ReservationRow(UUID reservationId, UUID spaceId, String spaceName, UUID userId, UUID slotId, String status,
                                 Instant startsAt, Instant endsAt, int partySize, Instant checkedInAt, Instant cancelledAt, UUID seriesId,
                                 Instant releasedAt, String releaseReason) {
    }

    private static final String RESERVATION = """
            SELECT r.reservation_id, r.space_id, s.name, r.app_user_id, r.calendar_slot_id, r.status, r.starts_at, r.ends_at,
                   r.party_size, r.checked_in_at, r.cancelled_at, r.series_id, r.released_at, r.release_reason
              FROM reservation r JOIN space s ON s.space_id = r.space_id
            """;

    private final JdbcClient jdbc;

    BookingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static OffsetDateTime utc(Instant t) {
        return t == null ? null : OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    public Policy policy(UUID spaceId) {
        return jdbc.sql("""
                        SELECT slot_minutes, min_minutes, max_minutes, max_advance_days, max_active_per_user, cancel_deadline_minutes,
                               no_show_release_minutes, waitlist_enabled, max_per_day_per_user, check_in_required, waitlist_offer_minutes
                          FROM booking_policy WHERE space_id = ?
                        """).param(spaceId)
                .query((rs, i) -> new Policy(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6),
                        rs.getInt(7), rs.getBoolean(8), rs.getInt(9), rs.getBoolean(10), rs.getInt(11)))
                .optional().orElse(Policy.DEFAULT);
    }

    /** Falso si el espacio se creó con una plantilla que no admite reservas y aún no tiene política propia (SPEC-030 R5). */
    public boolean reservable(UUID spaceId) {
        return jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM booking_disabled_space WHERE space_id = ?)").param(spaceId)
                .query(Boolean.class).single();
    }

    void disableBooking(UUID spaceId) {
        jdbc.sql("INSERT INTO booking_disabled_space (space_id) VALUES (?) ON CONFLICT (space_id) DO NOTHING").param(spaceId).update();
    }

    /** Fijar la política habilita las reservas del espacio (SPEC-030 R5). */
    void savePolicy(UUID spaceId, Policy p) {
        jdbc.sql("DELETE FROM booking_disabled_space WHERE space_id = ?").param(spaceId).update();
        jdbc.sql("""
                        INSERT INTO booking_policy (space_id, slot_minutes, min_minutes, max_minutes, max_advance_days, max_active_per_user,
                               cancel_deadline_minutes, no_show_release_minutes, waitlist_enabled, max_per_day_per_user, check_in_required,
                               waitlist_offer_minutes, updated_at)
                        VALUES (:s, :a, :b, :c, :d, :e, :f, :g, :h, :i, :j, :k, now())
                        ON CONFLICT (space_id) DO UPDATE SET slot_minutes = excluded.slot_minutes, min_minutes = excluded.min_minutes,
                               max_minutes = excluded.max_minutes, max_advance_days = excluded.max_advance_days,
                               max_active_per_user = excluded.max_active_per_user, cancel_deadline_minutes = excluded.cancel_deadline_minutes,
                               no_show_release_minutes = excluded.no_show_release_minutes, waitlist_enabled = excluded.waitlist_enabled,
                               max_per_day_per_user = excluded.max_per_day_per_user, check_in_required = excluded.check_in_required,
                               waitlist_offer_minutes = excluded.waitlist_offer_minutes, updated_at = now()
                        """)
                .param("s", spaceId).param("a", p.slotMinutes()).param("b", p.minMinutes()).param("c", p.maxMinutes())
                .param("d", p.maxAdvanceDays()).param("e", p.maxActivePerUser()).param("f", p.cancelDeadlineMinutes())
                .param("g", p.noShowReleaseMinutes()).param("h", p.waitlistEnabled()).param("i", p.maxPerDayPerUser())
                .param("j", p.checkInRequired()).param("k", p.waitlistOfferMinutes()).update();
    }

    /** Serializa las reservas de una misma persona en un espacio hasta el fin de la transacción (cupos sin carreras). */
    void lockUser(UUID spaceId, UUID userId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:k, 0))").param("k", spaceId + "|" + userId).query().singleRow();
    }

    /**
     * Candado de ofertas del espacio (R11): las reservas lo toman compartido y quien emite ofertas, exclusivo. Así una oferta nunca se
     * emite sobre una franja que otra transacción está reservando, ni una reserva ignora una oferta recién emitida.
     */
    public void lockOffers(UUID spaceId, boolean exclusive) {
        jdbc.sql("SELECT " + (exclusive ? "pg_advisory_xact_lock" : "pg_advisory_xact_lock_shared") + "(hashtextextended(:k, 0))")
                .param("k", "offers|" + spaceId).query().singleRow();
    }

    /** Hay una oferta vigente de otra persona que se superpone con el intervalo (R11). */
    public boolean offerPending(UUID spaceId, UUID userId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM waitlist_entry WHERE space_id = :s AND status = 'offered' AND app_user_id <> :u
                                          AND slot && tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)'))
                        """).param("s", spaceId).param("u", userId).param("a", utc(from)).param("b", utc(to)).query(Boolean.class).single();
    }

    int countActive(UUID userId, UUID spaceId, Instant now) {
        return jdbc.sql("SELECT count(*) FROM reservation WHERE app_user_id = ? AND space_id = ? AND status = 'confirmed' AND ends_at > ?")
                .param(userId).param(spaceId).param(utc(now)).query(Integer.class).single();
    }

    public int countInRange(UUID userId, UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT count(*) FROM reservation WHERE app_user_id = ? AND space_id = ? AND status = 'confirmed'
                           AND starts_at >= ? AND starts_at < ?
                        """).param(userId).param(spaceId).param(utc(from)).param(utc(to)).query(Integer.class).single();
    }

    /** Inserta la franja activa; {@code false} si el {@code EXCLUDE} la rechaza por solape (INV-04). */
    public boolean insertSlot(UUID slotId, UUID spaceId, String kind, Instant from, Instant to) {
        return jdbc.sql("""
                        INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status)
                        VALUES (:id, :s, tstzrange(CAST(:a AS timestamptz), CAST(:b AS timestamptz), '[)'), :k, 'active')
                        ON CONFLICT DO NOTHING
                        """).param("id", slotId).param("s", spaceId).param("a", utc(from)).param("b", utc(to)).param("k", kind)
                .update() == 1;
    }

    void insertReservation(UUID id, UUID spaceId, UUID slotId, UUID userId, Instant from, Instant to, int party, UUID seriesId,
                           Instant at) {
        jdbc.sql("""
                        INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at,
                                                 party_size, series_id, created_at)
                        VALUES (?, ?, ?, ?, 'confirmed', ?, ?, ?, ?, ?)
                        """).param(id).param(spaceId).param(slotId).param(userId).param(utc(from)).param(utc(to)).param(party)
                .param(seriesId).param(utc(at)).update();
    }

    public Optional<ReservationRow> find(UUID spaceId, UUID reservationId, boolean forUpdate) {
        return jdbc.sql(RESERVATION + " WHERE r.reservation_id = ? AND r.space_id = ?" + (forUpdate ? " FOR UPDATE OF r" : ""))
                .param(reservationId).param(spaceId).query(BookingStore::row).optional();
    }

    public void setSlotStatus(UUID spaceId, UUID slotId, String status) {
        jdbc.sql("UPDATE calendar_slot SET status = ?, updated_at = now() WHERE space_id = ? AND calendar_slot_id = ?")
                .param(status).param(spaceId).param(slotId).update();
    }

    public void markCancelled(UUID reservationId, Instant at) {
        markCancelled(reservationId, at, null);
    }

    /** Cancela guardando el motivo (FE-201); nulo si no lo hay. */
    public void markCancelled(UUID reservationId, Instant at, String reason) {
        jdbc.sql("UPDATE reservation SET status = 'cancelled', cancelled_at = ?, cancel_reason = ? WHERE reservation_id = ?")
                .param(utc(at)).param(reason).param(reservationId).update();
    }

    /** Franjas activas que se cruzan con el intervalo; {@code exceptReservations} omite las de reservas (validación previa). */
    int activeOverlaps(UUID spaceId, Instant from, Instant to, boolean exceptReservations) {
        return jdbc.sql("SELECT count(*) FROM calendar_slot WHERE space_id = ? AND status = 'active' "
                        + "AND slot && tstzrange(CAST(? AS timestamptz), CAST(? AS timestamptz), '[)')"
                        + (exceptReservations ? " AND kind <> 'reservation'" : ""))
                .param(spaceId).param(utc(from)).param(utc(to)).query(Integer.class).single();
    }

    /** Reservas confirmadas que se cruzan con el intervalo, sin bloquearlas. */
    int confirmedOverlaps(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("SELECT count(*) FROM reservation WHERE space_id = ? AND status = 'confirmed' AND starts_at < ? AND ends_at > ?")
                .param(spaceId).param(utc(to)).param(utc(from)).query(Integer.class).single();
    }

    void markCheckedIn(UUID reservationId, Instant at) {
        jdbc.sql("UPDATE reservation SET checked_in_at = ? WHERE reservation_id = ?").param(utc(at)).param(reservationId).update();
    }

    /** Reservas confirmadas del espacio que se cruzan con el intervalo, bloqueadas para liberarlas por un cierre. */
    List<ReservationRow> lockConfirmedOverlapping(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql(RESERVATION + """
                         WHERE r.space_id = :s AND r.status = 'confirmed'
                           AND r.starts_at < CAST(:b AS timestamptz) AND r.ends_at > CAST(:a AS timestamptz)
                         ORDER BY r.reservation_id FOR UPDATE OF r
                        """).param("s", spaceId).param("a", utc(from)).param("b", utc(to)).query(BookingStore::row).list();
    }

    void markReleased(UUID reservationId) {
        release(reservationId, "closure", null);
    }

    /** Libera la reserva con motivo y hora (DPR-082: ck_reservation_released exige ambos); {@code at} nulo usa la hora de la base. */
    public void release(UUID reservationId, String reason, Instant at) {
        jdbc.sql("""
                        UPDATE reservation SET status = 'released', released_at = COALESCE(CAST(:at AS timestamptz), now()),
                               release_reason = :why
                         WHERE reservation_id = :id
                        """).param("at", utc(at)).param("why", reason).param("id", reservationId).update();
    }

    /** Página de reservas por persona (AP-13) o por espacio (AP-12); orden {@code (starts_at, id)} descendente con cursor. */
    List<ReservationRow> page(UUID userId, UUID spaceId, Instant from, Instant to, Instant afterTs, UUID afterId, int limit) {
        return jdbc.sql(RESERVATION + """
                         WHERE (CAST(:u AS uuid) IS NULL OR r.app_user_id = :u) AND (CAST(:s AS uuid) IS NULL OR r.space_id = :s)
                           AND (CAST(:from AS timestamptz) IS NULL OR r.ends_at > :from) AND (CAST(:to AS timestamptz) IS NULL OR r.starts_at < :to)
                           AND (CAST(:ts AS timestamptz) IS NULL OR (r.starts_at, r.reservation_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                         ORDER BY r.starts_at DESC, r.reservation_id DESC LIMIT :limit
                        """).param("u", userId).param("s", spaceId).param("from", utc(from)).param("to", utc(to))
                .param("ts", utc(afterTs)).param("id", afterId).param("limit", limit).query(BookingStore::row).list();
    }

    private static ReservationRow row(ResultSet rs, int i) throws SQLException {
        return new ReservationRow(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getObject(4, UUID.class),
                rs.getObject(5, UUID.class), rs.getString(6), instant(rs, 7), instant(rs, 8), rs.getInt(9), instant(rs, 10), instant(rs, 11),
                rs.getObject(12, UUID.class), instant(rs, 13), rs.getString(14));
    }

    public static Instant instant(ResultSet rs, int col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
