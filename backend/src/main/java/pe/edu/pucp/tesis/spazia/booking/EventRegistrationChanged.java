package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: cambió la inscripción de una persona en un evento con cupo (SPEC-025, FE-31); notification avisa con
 * {@code source_kind = event_registration}.
 */
public record EventRegistrationChanged(UUID eventId, UUID registrationId, UUID spaceId, UUID bookingEventId, UUID userId,
                                       Change change, Instant occurredAt) {

    public enum Change { REGISTERED, CANCELLED, PROMOTED_FROM_WAITLIST }
}
