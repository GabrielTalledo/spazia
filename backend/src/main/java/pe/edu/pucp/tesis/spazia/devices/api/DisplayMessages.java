package pe.edu.pucp.tesis.spazia.devices.api;

import java.util.UUID;

/**
 * Mensaje en la pantalla de los nodos pedido por otro módulo (T-21 {@code send_display_message}; SPEC-028 §2.2, FE-117, INV-09,
 * INV-05): reutiliza los mensajes de pantalla de devices, que autoriza con el rol y el ámbito de la sesión de quien actúa.
 */
public interface DisplayMessages {

    /** Validación previa sin efecto; devuelve cuántas pantallas mostrarían el mensaje. */
    int preview(UUID actorId, Request request);

    /**
     * Guarda el mensaje a nombre de {@code actorId} y lo auditará como los creados a mano. Debe llamarse dentro de una transacción: la
     * orden al nodo se emite solo después de confirmarse.
     */
    UUID send(UUID actorId, Request request);

    /**
     * {@code nodeId} nulo significa todas las pantallas del espacio; {@code ttlSeconds} va de 5 a 3600 (catálogo del nodo);
     * {@code style} (announcement, info, caution, warning o alert) es opcional: nulo deja que el nodo use la severidad (CAMBIO-017).
     */
    record Request(UUID spaceId, UUID nodeId, String text, String severity, String style, int ttlSeconds) {
    }

    /** Motivo del rechazo. */
    enum Refusal { FORBIDDEN, NODE_UNAVAILABLE, INVALID }

    /** Rechazo de dominio con un mensaje para la persona. */
    final class Refused extends RuntimeException {
        private final Refusal refusal;

        public Refused(Refusal refusal, String message) {
            super(message, null, false, false);
            this.refusal = refusal;
        }

        public Refusal refusal() {
            return refusal;
        }
    }
}
