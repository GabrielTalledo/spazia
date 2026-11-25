package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;

/**
 * Procesa un mensaje de la cola y confirma su transacción antes de volver. Devuelve el resultado si el mensaje se debe borrar
 * (aceptado o rechazado sin reintento, R14); lanza una excepción si debe volver a la cola (falla de dependencia o error inesperado).
 */
interface MessageProcessor {

    Result process(String body, Map<String, String> attributes, Instant sentToQueueAt);

    /** {@code accepted} indica que se guardó; si no, {@code reason} dice por qué se rechazó. */
    record Result(boolean accepted, RejectReason reason) {
    }
}
