package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/** Evento: una reserva quedó confirmada (SPEC-021 §2.2, FE-04); notification crea el aviso y el recordatorio. */
public record ReservationConfirmed(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant startsAt, Instant endsAt,
                                   int partySize, Instant bookedAt) {
}
