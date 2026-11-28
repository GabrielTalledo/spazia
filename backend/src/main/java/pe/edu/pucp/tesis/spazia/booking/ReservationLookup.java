package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Consultas de reservas para otros módulos (SPEC-021 §2.2, FE-29, R10): audiencias de avisos, titulares afectados por un cierre y la
 * reserva que vuelve a comprobar un recordatorio. Así {@code notification} no lee la tabla {@code reservation}. Devuelve titulares sin
 * filtrar por estado de la cuenta: eso lo decide quien envía.
 */
public interface ReservationLookup {

    /** Franja de una reserva confirmada. */
    record ConfirmedSlot(UUID reservationId, UUID spaceId, UUID userId, Instant startsAt, Instant endsAt, int partySize) {
    }

    /** Titulares distintos con una reserva {@code confirmed} del espacio que se cruza con {@code [from, to)}. */
    List<UUID> holdersOverlapping(UUID spaceId, Instant from, Instant to);

    /** Titulares distintos con alguna reserva del espacio que empieza desde {@code since} (usuarios del espacio, FE-29). */
    List<UUID> holdersSince(UUID spaceId, Instant since);

    /** Titulares distintos de las reservas indicadas del espacio (las liberadas por un cierre, NE-03). */
    List<UUID> holdersOf(UUID spaceId, Collection<UUID> reservationIds);

    /** La reserva si sigue {@code confirmed}; vacío si se canceló, liberó o no existe en el espacio. */
    Optional<ConfirmedSlot> confirmed(UUID spaceId, UUID reservationId);
}
