package pe.edu.pucp.tesis.spazia.booking.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Cupo de un evento con inscripción (SPEC-025, FE-31). Lo consultan notification (boletín) y assistant (T-22) sin leer
 * tablas de booking. {@code capacity} nulo significa evento sin cupo declarado.
 */
public interface EventCapacity {

    /** Asientos del evento del espacio; vacío si el evento no existe en ese espacio. */
    Optional<Seats> seats(UUID spaceId, UUID eventId);

    /** Asientos: cupo (nulo si no hay), inscritos confirmados y retenidos por ofertas de lista de espera. */
    record Seats(Integer capacity, int registered, int held) {

        /** Plazas libres; nulo si el evento no tiene cupo. */
        public Integer available() {
            return capacity == null ? null : Math.max(0, capacity - registered - held);
        }
    }
}
