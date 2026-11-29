package pe.edu.pucp.tesis.spazia.booking.internal.series;

import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.instant;
import static pe.edu.pucp.tesis.spazia.booking.internal.BookingStore.utc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** SQL de las series de reserva y sus ocurrencias, una fila por fecha (SPEC-025 §2.3, R5–R7). */
@Component
class SeriesStore {

    record Series(UUID seriesId, UUID spaceId, UUID userId, SeriesRule rule, String status, Instant createdAt) {
    }

    record Occurrence(UUID seriesId, LocalDate occursOn, Instant startsAt, Instant endsAt, String status, UUID reservationId,
                      String conflictCode) {
    }

    private static final String SERIES = """
            SELECT series_id, space_id, app_user_id, array_to_string(by_weekday, ','), interval_weeks, start_time, duration_minutes,
                   first_date, until_date, party_size, status, created_at FROM reservation_series
            """;
    private static final String OCCURRENCE = """
            SELECT series_id, occurs_on, starts_at, ends_at, status, reservation_id, conflict_code FROM reservation_series_occurrence
            """;

    private final JdbcClient jdbc;

    SeriesStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID seriesId, UUID spaceId, UUID userId, SeriesRule r, Instant at) {
        String days = r.byWeekday().stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
        jdbc.sql("""
                        INSERT INTO reservation_series (series_id, space_id, app_user_id, by_weekday, interval_weeks, start_time,
                               duration_minutes, first_date, until_date, timezone, party_size, status, created_at)
                        VALUES (:id, :s, :u, string_to_array(:days, ',')::smallint[], :iw, :st, :dm, :fd, :ud, :tz, :party, 'active', :at)
                        """).param("id", seriesId).param("s", spaceId).param("u", userId).param("days", days)
                .param("iw", r.intervalWeeks()).param("st", r.startTime()).param("dm", r.durationMinutes()).param("fd", r.firstDate())
                .param("ud", r.untilDate()).param("tz", SeriesRule.ZONE.getId()).param("party", r.partySize()).param("at", utc(at))
                .update();
    }

    void insert(Occurrence o, UUID spaceId) {
        jdbc.sql("""
                        INSERT INTO reservation_series_occurrence (series_id, occurs_on, space_id, starts_at, ends_at, status,
                               reservation_id, conflict_code)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """).param(o.seriesId()).param(o.occursOn()).param(spaceId).param(utc(o.startsAt())).param(utc(o.endsAt()))
                .param(o.status()).param(o.reservationId()).param(o.conflictCode()).update();
    }

    void update(Occurrence o) {
        jdbc.sql("""
                        UPDATE reservation_series_occurrence SET status = ?, reservation_id = ?, conflict_code = ?
                         WHERE series_id = ? AND occurs_on = ?
                        """).param(o.status()).param(o.reservationId()).param(o.conflictCode()).param(o.seriesId()).param(o.occursOn())
                .update();
    }

    Optional<Series> find(UUID spaceId, UUID seriesId, boolean forUpdate) {
        return jdbc.sql(SERIES + " WHERE space_id = ? AND series_id = ?" + (forUpdate ? " FOR UPDATE" : ""))
                .param(spaceId).param(seriesId).query(SeriesStore::series).optional();
    }

    /** Series de la persona, más recientes primero (ix_reservation_series_user). */
    List<Series> page(UUID userId, Instant afterTs, UUID afterId, int limit) {
        return jdbc.sql(SERIES + """
                         WHERE app_user_id = :u
                           AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, series_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))
                         ORDER BY created_at DESC, series_id DESC LIMIT :limit
                        """).param("u", userId).param("ts", utc(afterTs)).param("id", afterId).param("limit", limit)
                .query(SeriesStore::series).list();
    }

    List<Occurrence> occurrences(UUID seriesId) {
        return jdbc.sql(OCCURRENCE + " WHERE series_id = ? ORDER BY occurs_on").param(seriesId).query(SeriesStore::occurrence).list();
    }

    /** Pendientes de series vigentes que ya podrían entrar en la ventana de anticipación (ix_reservation_series_occurrence_pending). */
    List<Occurrence> pending(Instant until) {
        return jdbc.sql(OCCURRENCE + " WHERE status = 'pending' AND starts_at <= ? ORDER BY starts_at, series_id")
                .param(utc(until)).query(SeriesStore::occurrence).list();
    }

    /** Bloquea la ocurrencia si sigue pendiente; otra ejecución que la tenga tomada se salta. */
    Optional<Occurrence> lockPending(UUID seriesId, LocalDate day) {
        return jdbc.sql(OCCURRENCE + " WHERE series_id = ? AND occurs_on = ? AND status = 'pending' FOR UPDATE SKIP LOCKED")
                .param(seriesId).param(day).query(SeriesStore::occurrence).optional();
    }

    Optional<Series> find(UUID seriesId) {
        return jdbc.sql(SERIES + " WHERE series_id = ?").param(seriesId).query(SeriesStore::series).optional();
    }

    void markCancelled(UUID seriesId, Instant at) {
        jdbc.sql("UPDATE reservation_series SET status = 'cancelled', cancelled_at = ? WHERE series_id = ?")
                .param(utc(at)).param(seriesId).update();
    }

    /** Marca como terminadas las series vigentes sin fechas por materializar ni por venir. */
    void finish(Instant now) {
        jdbc.sql("""
                        UPDATE reservation_series s SET status = 'finished'
                         WHERE s.status = 'active' AND NOT EXISTS (SELECT 1 FROM reservation_series_occurrence o
                               WHERE o.series_id = s.series_id AND (o.status = 'pending' OR o.ends_at > ?))
                        """).param(utc(now)).update();
    }

    private static Series series(ResultSet rs, int i) throws SQLException {
        Set<Integer> days = Arrays.stream(rs.getString(4).split(",")).map(Integer::valueOf)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        SeriesRule rule = new SeriesRule(days, rs.getInt(5), rs.getObject(6, LocalTime.class), rs.getInt(7),
                rs.getObject(8, LocalDate.class), rs.getObject(9, LocalDate.class), (Integer) rs.getObject(10));
        return new Series(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rule, rs.getString(11),
                instant(rs, 12));
    }

    private static Occurrence occurrence(ResultSet rs, int i) throws SQLException {
        return new Occurrence(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), instant(rs, 3), instant(rs, 4),
                rs.getString(5), rs.getObject(6, UUID.class), rs.getString(7));
    }
}
