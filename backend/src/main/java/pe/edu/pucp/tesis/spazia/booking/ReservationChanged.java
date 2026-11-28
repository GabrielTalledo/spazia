package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/** Evento declarado ahora (SPEC-021 §2.2): hoy ninguna operación cambia una reserva; lo publicará la que se agregue. */
public record ReservationChanged(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant previousStartsAt,
                                 Instant previousEndsAt, Instant startsAt, Instant endsAt, int partySize, Instant changedAt) {
}
