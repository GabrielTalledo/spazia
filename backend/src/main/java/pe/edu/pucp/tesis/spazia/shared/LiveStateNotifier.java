package pe.edu.pucp.tesis.spazia.shared;

import java.time.Instant;
import java.util.UUID;

/**
 * Aviso de cambio de estado de un espacio hacia los clientes en vivo (03 D-08 L982): lo usan {@code telemetry} y {@code occupancy}.
 * La versión es el instante de escritura en microsegundos, así que crece de forma monótona entre ambos módulos.
 */
public interface LiveStateNotifier {

    /** Emite {@code pg_notify} en el canal {@code spazia_live}; se entrega al confirmar la transacción en curso. */
    void stateChanged(UUID space, Instant updatedAt);

    /** Avisa el estado de una orden a quienes ven el espacio: evento SSE {@code command} con {@code data} ya serializado (D-08 L982). */
    void commandChanged(UUID space, String data);

    /** Avisa un cambio de alerta (apertura, reconocimiento, escalamiento o cierre): evento SSE {@code alert}, solo para operador y admin del espacio. */
    void alertChanged(UUID space, String data);
}
