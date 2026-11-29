package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Reserva y cancelación para otros módulos (SPEC-028 §2.2, FE-203, FE-204, INV-04): la validación previa no escribe nada y la
 * ejecución pasa por las mismas reglas que la API, con la identidad de quien confirma. Debe llamarse dentro de una transacción.
 */
public interface ReservationCommands {

    /** Causa de un rechazo, traducible a un código de propuesta. */
    enum Refusal { SLOT_TAKEN, POLICY, CANCELLATION_WINDOW, CONFLICT, NOT_FOUND, FORBIDDEN }

    /** Rechazo del dominio con un mensaje en español para la persona. */
    final class Refused extends RuntimeException {
        private final Refusal refusal;

        public Refused(Refusal refusal, String humanMessage) {
            super(humanMessage, null, false, false);
            this.refusal = refusal;
        }

        public Refusal refusal() {
            return refusal;
        }
    }

    /** Reserva vigente que se propone cancelar. */
    record Target(UUID reservationId, UUID spaceId, UUID holderId, Instant startsAt, Instant endsAt, int partySize) {
    }

    /** Comprueba política, cupos, ofertas y franja libre sin escribir; lanza {@link Refused}. */
    void previewCreate(UUID spaceId, UUID userId, Instant from, Instant to, int party);

    /** Crea la reserva confirmada y devuelve su identificador; lanza {@link Refused}. */
    UUID create(UUID spaceId, UUID userId, Instant from, Instant to, int party);

    /** Reserva vigente que {@code actorId} con {@code role} puede cancelar; lanza {@link Refused}. */
    Target previewCancel(UUID spaceId, UUID reservationId, UUID actorId, String role);

    /** Cancela con el motivo (o nulo), libera la franja y publica el hecho; lanza {@link Refused}. */
    void cancel(UUID spaceId, UUID reservationId, UUID actorId, String role, String reason);
}
