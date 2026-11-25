package pe.edu.pucp.tesis.spazia.shared;

import java.util.UUID;

/**
 * Flujos SSE abiertos por usuario y espacio (03 D-08, DLT-028, modules.md §5). {@code identity} los cierra al terminar o revocar una
 * sesión y al retirar un espacio a un operador, sin esperar al vencimiento de la sesión; el cierre ocurre en menos de 5 s.
 */
public interface LiveStreams {

    /** Cierra todos los flujos del usuario (sesión cerrada o revocada). */
    void closeUser(UUID userId);

    /** Cierra los flujos de quienes dejan de poder ver el espacio (operadores; el administrador conserva el alcance global). */
    void closeSpace(UUID spaceId);
}
