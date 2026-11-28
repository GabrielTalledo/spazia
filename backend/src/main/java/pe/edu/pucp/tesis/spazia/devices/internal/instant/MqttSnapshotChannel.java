package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;

/**
 * Canal efímero real (ADR-0024, INV-07): un cliente MQTT 5 por captura sobre WebSocket, suscrito con QoS 0 al tópico exacto, sin sesión
 * persistente ni reconexión, que se cierra siempre. La imagen queda en memoria y nunca se registra.
 */
final class MqttSnapshotChannel implements SnapshotChannel {

    private static final long HANDSHAKE_MILLIS = 10_000;

    private final String environment;
    private final Supplier<URI> server;

    MqttSnapshotChannel(String environment, Supplier<URI> server) {
        this.environment = environment;
        this.server = server;
    }

    @Override
    public Optional<Reply> exchange(UUID nodeId, UUID commandId, Duration wait, Runnable publish) {
        String topic = SnapshotTopics.reply(environment, nodeId, commandId);
        CompletableFuture<Reply> reply = new CompletableFuture<>();
        MqttAsyncClient client = null;
        try {
            client = new MqttAsyncClient(server.get().toString(), SnapshotTopics.clientId(environment, commandId), new MemoryPersistence());
            client.setCallback(new Receiver(topic, reply));
            MqttConnectionOptions options = new MqttConnectionOptions();
            options.setCleanStart(true);
            options.setSessionExpiryInterval(0L);
            options.setAutomaticReconnect(false);
            options.setConnectionTimeout((int) (HANDSHAKE_MILLIS / 1000));
            client.connect(options).waitForCompletion(HANDSHAKE_MILLIS);
            client.subscribe(topic, 0).waitForCompletion(HANDSHAKE_MILLIS);
            publish.run();
            return Optional.of(reply.get(wait.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException silent) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (MqttException e) {
            // Solo el código: el mensaje de la causa puede llevar la URL firmada.
            throw new IllegalStateException("Canal MQTT no disponible (código " + e.getReasonCode() + ")");
        } catch (ExecutionException e) {
            throw new IllegalStateException("El canal MQTT se cerró antes de recibir la respuesta");
        } finally {
            close(client);
        }
    }

    private static void close(MqttAsyncClient client) {
        if (client == null) {
            return;
        }
        try {
            if (client.isConnected()) {
                client.disconnectForcibly(0, 1_000, true);
            }
            client.close(true);
        } catch (MqttException e) {
            throw new IllegalStateException("No se pudo cerrar el canal MQTT (código " + e.getReasonCode() + ")");
        }
    }

    /** Completa con el primer mensaje del tópico exacto; un objeto JSON es el error que informa el nodo. */
    private record Receiver(String topic, CompletableFuture<Reply> reply) implements MqttCallback {

        @Override
        public void messageArrived(String received, MqttMessage message) {
            if (topic.equals(received)) {
                byte[] body = message.getPayload();
                reply.complete(new Reply(body, body.length > 0 && body[0] == '{'));
            }
        }

        @Override
        public void disconnected(MqttDisconnectResponse response) {
            reply.completeExceptionally(new IllegalStateException("desconectado"));
        }

        @Override
        public void mqttErrorOccurred(MqttException error) {
            reply.completeExceptionally(new IllegalStateException("error de protocolo"));
        }

        @Override
        public void deliveryComplete(IMqttToken token) {
        }

        @Override
        public void connectComplete(boolean reconnect, String serverUri) {
        }

        @Override
        public void authPacketArrived(int reasonCode, MqttProperties properties) {
        }
    }
}
