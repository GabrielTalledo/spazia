package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Cierres del espacio para otros módulos (SPEC-028 §2.2, FE-205, INV-04): la validación previa no escribe y la creación usa la misma
 * franja única que la API. Los rechazos son {@link ReservationCommands.Refused}. Debe llamarse dentro de una transacción.
 */
public interface ClosureCommands {

    /** Reservas confirmadas que el cierre liberaría; lanza {@code Refused} si el cierre no procede. */
    int previewClosure(UUID spaceId, Instant from, Instant to, String reason, String description, boolean notify);

    /** Crea el cierre y devuelve su identificador. */
    UUID createClosure(UUID spaceId, UUID actorId, Instant from, Instant to, String reason, String description, boolean notify);

    /** El cierre existe en el espacio; lo usan quienes lo referencian (un aviso) para responder 404 en vez de violar la clave. */
    boolean closureExists(UUID spaceId, UUID closureId);
}
