package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.booking.ReservationLookup;

/**
 * Implementación de {@link ReservationLookup} (SPEC-021 §2.2): lecturas de solo consulta sobre {@code reservation}, todas acotadas por
 * espacio y servidas por {@code ix_reservation_space_start (space_id, starts_at)} o por la clave primaria.
 */
@Service
class ReservationLookupService implements ReservationLookup {

    private final JdbcClient jdbc;

    ReservationLookupService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<UUID> holdersOverlapping(UUID spaceId, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT DISTINCT app_user_id FROM reservation
                         WHERE space_id = ? AND status = 'confirmed' AND starts_at < ? AND ends_at > ?
                         ORDER BY 1
                        """)
                .param(spaceId).param(utc(to)).param(utc(from)).query(UUID.class).list();
    }

    @Override
    public List<UUID> holdersSince(UUID spaceId, Instant since) {
        return jdbc.sql("SELECT DISTINCT app_user_id FROM reservation WHERE space_id = ? AND starts_at >= ? ORDER BY 1")
                .param(spaceId).param(utc(since)).query(UUID.class).list();
    }

    @Override
    public List<UUID> holdersOf(UUID spaceId, Collection<UUID> reservationIds) {
        if (reservationIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT DISTINCT app_user_id FROM reservation WHERE space_id = :space AND reservation_id IN (:ids) ORDER BY 1")
                .param("space", spaceId).param("ids", List.copyOf(reservationIds)).query(UUID.class).list();
    }

    @Override
    public Optional<ConfirmedSlot> confirmed(UUID spaceId, UUID reservationId) {
        return jdbc.sql("""
                        SELECT reservation_id, space_id, app_user_id, starts_at, ends_at, party_size FROM reservation
                         WHERE reservation_id = ? AND space_id = ? AND status = 'confirmed'
                        """)
                .param(reservationId).param(spaceId)
                .query((rs, i) -> new ConfirmedSlot(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getObject(4, OffsetDateTime.class).toInstant(), rs.getObject(5, OffsetDateTime.class).toInstant(),
                        rs.getInt(6)))
                .optional();
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
