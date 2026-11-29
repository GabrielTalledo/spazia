package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: se ofreció a la primera persona de la lista de espera una franja o plaza liberada (SPEC-025, FE-30).
 * notification lo convierte en aviso con {@code source_kind = waitlist_offer}. {@code eventId} es nulo si la oferta es de una franja.
 */
public record WaitlistOfferIssued(UUID eventId, UUID waitlistEntryId, UUID spaceId, UUID userId, UUID bookingEventId,
                                  Instant slotStartsAt, Instant slotEndsAt, Instant offerExpiresAt, Instant occurredAt) {
}
