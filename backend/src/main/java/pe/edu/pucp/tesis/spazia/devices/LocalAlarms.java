package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/**
 * API pública de la alarma local del nodo disparada por una regla (FE-100, F-02): aviso en pantalla y patrón sonoro al abrirse la
 * alerta y {@code clear_display} al cerrarse. Órdenes de origen {@code system} con el {@code alert_id} como origen, auditadas
 * (DLT-019) e idempotentes por episodio: repetir la llamada no emite otra orden al mismo nodo.
 */
public interface LocalAlarms {

    /**
     * Emite a cada nodo asignado al espacio {@code display_message} con {@code text} y {@code severity} ({@code info}, {@code warning}
     * o {@code critical}), {@code style} opcional del aviso (command.v1: announcement, info, caution, warning o alert; nulo lo omite,
     * CAMBIO-017) y, si {@code sound}, {@code play_sound} con el patrón {@code alert}. Devuelve cuántas órdenes nuevas emitió.
     */
    int raise(UUID spaceId, UUID alertId, String severity, String style, String text, boolean sound);

    /** Igual que {@link #raise(UUID, UUID, String, String, String, boolean)} sin tipo de mensaje: el nodo usa la severidad. */
    default int raise(UUID spaceId, UUID alertId, String severity, String text, boolean sound) {
        return raise(spaceId, alertId, severity, null, text, sound);
    }

    /** Emite {@code clear_display} a los nodos que recibieron el aviso de esa alerta; devuelve cuántas órdenes nuevas emitió. */
    int clear(UUID spaceId, UUID alertId);
}
