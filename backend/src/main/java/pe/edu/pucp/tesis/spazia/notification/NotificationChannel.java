package pe.edu.pucp.tesis.spazia.notification;

import java.util.Map;
import java.util.Optional;

/**
 * Puerto de canal externo de notificación (D-17, RF-13, ADR-0016): un adaptador por proveedor (correo hoy; Telegram o SES después). La
 * plataforma no pasa por este puerto: el aviso se registra en la base antes de llamar a cualquier canal, así ninguno lo condiciona
 * (INV-10).
 */
public interface NotificationChannel {

    /** Canal que atiende, igual al valor de {@code notification.channel} ({@code email}). */
    String channel();

    /**
     * Entrega un mensaje ya agrupado. Lanza {@link DeliveryFailed} si el proveedor no lo acepta; quien llama decide el reintento.
     */
    void send(Message message);

    /** Mensaje con enlace a la plataforma y sin el detalle del aviso (D-17); {@code html} es opcional y {@code text} es su alternativa. */
    record Message(String to, String subject, String text, String html) {

        public Message(String to, String subject, String text) {
            this(to, subject, text, null);
        }
    }

    /** Sobre con cabeceras de baja ({@code List-Unsubscribe}, {@code List-Unsubscribe-Post}) y clave de idempotencia (SPEC-021 §2.2). */
    record Envelope(String to, String subject, String text, String html, Map<String, String> headers, String idempotencyKey) {
    }

    /** {@code providerMessageId} es nulo si el canal no lo informa. */
    record SendResult(String providerMessageId) {
    }

    enum DeliveryStatus { PENDING, DELIVERED, BOUNCED, COMPLAINED, UNKNOWN }

    /** Ampliación aditiva: por omisión delega en {@link #send(Message)} sin cabeceras ni identificador del proveedor. */
    default SendResult send(Envelope envelope) {
        send(new Message(envelope.to(), envelope.subject(), envelope.text(), envelope.html()));
        return new SendResult(null);
    }

    /** Estado de entrega informado por el proveedor; vacío si el canal no lo consulta. */
    default Optional<DeliveryStatus> deliveryStatus(String providerMessageId) {
        return Optional.empty();
    }

    /** El proveedor rechazó el mensaje o no respondió; {@code reason} es un texto breve sin datos personales. */
    class DeliveryFailed extends RuntimeException {

        public DeliveryFailed(String reason) {
            super(reason);
        }

        public DeliveryFailed(String reason, Throwable cause) {
            super(reason, cause);
        }
    }
}
