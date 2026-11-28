package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;

/** SPEC-024 R3, R4 e INV-07: el canal MQTT contra un broker real por WebSocket sin firma. */
@ExtendWith(OutputCaptureExtension.class)
class MqttSnapshotChannelIT {

    private static final GenericContainer<?> BROKER = new GenericContainer<>("eclipse-mosquitto:2")
            .withCopyToContainer(Transferable.of("listener 9001\nprotocol websockets\nallow_anonymous true\n"),
                    "/mosquitto/config/mosquitto.conf")
            .withExposedPorts(9001);

    @BeforeAll
    static void start() {
        BROKER.start();
    }

    @AfterAll
    static void stop() {
        BROKER.stop();
    }

    private static String url() {
        return "ws://" + BROKER.getHost() + ":" + BROKER.getMappedPort(9001) + "/mqtt";
    }

    @Test
    @DisplayName("Recibe solo el tópico exacto, no escribe la imagen en los registros y cierra siempre")
    void exactTopicAndAlwaysCloses(CapturedOutput output) {
        var channel = new MqttSnapshotChannel("test", () -> URI.create(url()));
        UUID node = UUID.randomUUID();
        UUID command = UUID.randomUUID();
        byte[] image = "IMAGEN-SECRETA".getBytes(StandardCharsets.US_ASCII);

        var reply = channel.exchange(node, command, Duration.ofSeconds(5), () -> {
            send(SnapshotTopics.reply("test", node, UUID.randomUUID()), new byte[] {1});
            send(SnapshotTopics.reply("test", node, command), image);
        });
        assertThat(reply).isPresent();
        assertThat(reply.get().body()).isEqualTo(image);
        assertThat(reply.get().json()).isFalse();

        UUID silent = UUID.randomUUID();
        assertThat(channel.exchange(node, silent, Duration.ofMillis(300), () -> { })).isEmpty();

        assertThat(output.getAll()).doesNotContain("IMAGEN-SECRETA");
        for (UUID id : new UUID[] {command, silent}) {
            String client = SnapshotTopics.clientId("test", id);
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> BROKER.getLogs().lines()
                    .anyMatch(line -> line.contains(client) && (line.contains("disconnect") || line.contains("closed"))));
        }
    }

    private static void send(String topic, byte[] body) {
        try {
            MqttClient node = new MqttClient(url(), "nodo-" + UUID.randomUUID(), new MemoryPersistence());
            node.connect();
            node.publish(topic, body, 0, false);
            node.disconnect();
            node.close();
        } catch (MqttException e) {
            throw new IllegalStateException(e);
        }
    }
}
