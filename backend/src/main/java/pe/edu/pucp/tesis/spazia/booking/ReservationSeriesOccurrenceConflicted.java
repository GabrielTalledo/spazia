package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: una ocurrencia de una serie de reservas no pudo crearse por choque con otra reserva o un cierre (SPEC-025, FE-32);
 * notification avisa con {@code source_kind = series_conflict}.
 */
public record ReservationSeriesOccurrenceConflicted(UUID eventId, UUID seriesId, UUID spaceId, UUID userId,
                                                    Instant startsAt, Instant endsAt, Instant occurredAt) {
}
