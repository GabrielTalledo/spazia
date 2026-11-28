package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

/**
 * Doble del canal efímero para local y pruebas (ADR-0023): un respondedor configurable hace de nodo; sin respondedor, el nodo calla
 * y la espera vence. Registra el último tópico suscrito para comprobar que es el exacto de la orden.
 */
public class InMemorySnapshotChannel implements SnapshotChannel {

    private final String environment;
    private final AtomicReference<BiFunction<UUID, UUID, Optional<Reply>>> responder = new AtomicReference<>((n, c) -> Optional.empty());
    private final AtomicReference<String> lastTopic = new AtomicReference<>();

    public InMemorySnapshotChannel(String environment) {
        this.environment = environment;
    }

    /** Cambia el comportamiento del nodo simulado: recibe nodo y orden y devuelve la respuesta, o vacío si calla. */
    public void respondWith(BiFunction<UUID, UUID, Optional<Reply>> next) {
        responder.set(next);
    }

    public String lastTopic() {
        return lastTopic.get();
    }

    @Override
    public Optional<Reply> exchange(UUID nodeId, UUID commandId, Duration timeout, Runnable publish) {
        lastTopic.set(SnapshotTopics.reply(environment, nodeId, commandId));
        publish.run();
        Optional<Reply> reply = responder.get().apply(nodeId, commandId);
        if (reply.isEmpty()) {
            try {
                Thread.sleep(Math.min(timeout.toMillis(), 50));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return reply;
    }
}
