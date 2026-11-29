package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Evento: cambió la inscripción de una persona en un evento con cupo (SPEC-025, FE-31); notification avisa con
 * {@code source_kind = event_registration}. {@code eventTitle} y {@code eventStartsAt} permiten nombrar el evento en el aviso sin
 * leer tablas de booking (DPR-094).
 */
public record EventRegistrationChanged(UUID eventId, UUID registrationId, UUID spaceId, UUID bookingEventId, UUID userId,
                                       Change change, String eventTitle, Instant eventStartsAt, Instant occurredAt) {

    public enum Change { REGISTERED, CANCELLED, PROMOTED_FROM_WAITLIST }
}
