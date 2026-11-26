package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Evento: se programó un cierre o mantenimiento (FE-09, FE-22). {@code affectedReservationIds} son las reservas que el cierre liberó;
 * quien envía el aviso (F3, NE-03) lo hace una sola vez por reserva con este evento. Se publica dentro de la transacción del cierre.
 */
public record ClosureScheduled(UUID closureId, UUID spaceId, Instant startsAt, Instant endsAt, String reason, boolean notifyAffected,
                               List<UUID> affectedReservationIds) {
}
