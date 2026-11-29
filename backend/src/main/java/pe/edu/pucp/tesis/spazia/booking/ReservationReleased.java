package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: una reserva se liberó por inasistencia o por cierre (SPEC-025, FE-29); dispara la oferta a la lista de espera y
 * el aviso {@code reservation_released} a la persona afectada.
 */
public record ReservationReleased(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant startsAt, Instant endsAt,
                                  Reason reason, Instant releasedAt) {

    /** Motivo persistido en {@code reservation.release_reason}. */
    public enum Reason { NO_SHOW, CLOSURE }
}
