package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/** Evento: una reserva se canceló (SPEC-021 §2.2); {@code reason} es legible o nulo. */
public record ReservationCancelled(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant startsAt, Instant endsAt,
                                   CancelledBy cancelledBy, String reason, Instant cancelledAt) {

    public enum CancelledBy { USER, OPERATOR, CLOSURE, SYSTEM }
}
