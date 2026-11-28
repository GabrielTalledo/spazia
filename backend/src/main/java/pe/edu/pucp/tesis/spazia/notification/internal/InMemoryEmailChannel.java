package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.ArrayList;
import java.util.List;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;

/**
 * Doble del correo cuando no hay proveedor configurado ({@code provider=none}, ADR-0016): guarda los mensajes en memoria y puede
 * simular un proveedor caído. Sirve al desarrollo local y a las pruebas de INV-10 y CP-37; nunca sale a la red.
 */
class InMemoryEmailChannel implements NotificationChannel {

    private final List<Message> sent = new ArrayList<>();
    private final List<Envelope> envelopes = new ArrayList<>();
    private volatile boolean down;

    @Override
    public String channel() {
        return "email";
    }

    @Override
    public synchronized void send(Message message) {
        if (down) {
            throw new DeliveryFailed("Proveedor de correo no disponible");
        }
        sent.add(message);
    }

    @Override
    public synchronized SendResult send(Envelope envelope) {
        send(new Message(envelope.to(), envelope.subject(), envelope.text(), envelope.html()));
        envelopes.add(envelope);
        return new SendResult("local-" + envelopes.size());
    }

    synchronized List<Envelope> envelopes() {
        return List.copyOf(envelopes);
    }

    synchronized List<Message> sent() {
        return List.copyOf(sent);
    }

    void down(boolean value) {
        this.down = value;
    }
}
