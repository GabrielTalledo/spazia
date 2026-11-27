package pe.edu.pucp.tesis.spazia.notification;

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
