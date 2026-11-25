package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.iot.IotClient;
import software.amazon.awssdk.services.iotdataplane.IotDataPlaneClient;

/**
 * Decisión 1 del lote (D-07, SPEC-007, INV-15): el adaptador real habla con el SDK de IoT contra un servidor HTTP local y usa el
 * Shadow {@code config}, el tópico de órdenes exacto con QoS 1 y el estado del certificado del principal del thing.
 */
class AwsDeviceGatewayTest {

    private ServerSocket server;
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private AwsDeviceGateway gateway;
    private final UUID node = UUID.randomUUID();

    /** Servidor HTTP mínimo con sockets bloqueantes: responde 200 y registra método, ruta y cuerpo de cada petición. */
    private void serve() {
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    String[] line = in.readLine().split(" ");
                    String target = line[0] + " " + URLDecoder.decode(line[1], StandardCharsets.UTF_8);
                    int length = 0;
                    for (String h = in.readLine(); h != null && !h.isEmpty(); h = in.readLine()) {
                        if (h.toLowerCase().startsWith("content-length:")) {
                            length = Integer.parseInt(h.substring(15).trim());
                        }
                    }
                    char[] body = new char[length];
                    for (int read = 0; read < length; ) {
                        read += in.read(body, read, length - read);
                    }
                    calls.add(target);
                    bodies.add(new String(body));
                    String reply = target.contains("/principals")
                            ? "{\"principals\":[\"arn:aws:iot:us-east-1:111122223333:cert/abc123\"]}" : "{}";
                    byte[] out = reply.getBytes(StandardCharsets.UTF_8);
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                            + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    socket.getOutputStream().write(out);
                } catch (Exception e) {
                    // El cierre del servidor al terminar la prueba interrumpe accept().
                }
            }
        });
    }

    @BeforeEach
    void start() throws Exception {
        server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        serve();
        URI endpoint = URI.create("http://127.0.0.1:" + server.getLocalPort());
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local"));
        IotDataPlaneClient data = IotDataPlaneClient.builder().region(Region.US_EAST_1).endpointOverride(endpoint)
                .credentialsProvider(credentials).build();
        IotClient control = IotClient.builder().region(Region.US_EAST_1).endpointOverride(endpoint)
                .credentialsProvider(credentials).build();
        gateway = new AwsDeviceGateway(data, control, "prod");
    }

    @AfterEach
    void stop() throws Exception {
        server.close();
    }

    @Test
    @DisplayName("D-07 / SPEC-007: Shadow con nombre config y orden en tesis-spazia/<entorno>/v1/<node_id>/commands con QoS 1")
    void shadowAndCommandNames() {
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"version\":1}}}");
        gateway.readConfigShadow(node);
        gateway.publishCommand(node, "{\"command_id\":\"x\"}");

        assertThat(calls).anySatisfy(c -> assertThat(c).startsWith("POST /things/" + node + "/shadow").contains("name=config"));
        assertThat(calls).anySatisfy(c -> assertThat(c).startsWith("GET /things/" + node + "/shadow").contains("name=config"));
        assertThat(calls).anySatisfy(c -> assertThat(c)
                .startsWith("POST /topics/tesis-spazia/prod/v1/" + node + "/commands").contains("qos=1"));
        assertThat(bodies).contains("{\"state\":{\"desired\":{\"version\":1}}}");
    }

    @Test
    @DisplayName("INV-15: el corte y la reactivación cambian el estado del certificado del principal del thing")
    void certificateStatus() {
        gateway.deactivateCertificate(node);
        gateway.activateCertificate(node);

        assertThat(calls).contains("GET /things/" + node + "/principals");
        assertThat(calls).anySatisfy(c -> assertThat(c).startsWith("PUT /certificates/abc123").contains("newStatus=INACTIVE"));
        assertThat(calls).anySatisfy(c -> assertThat(c).startsWith("PUT /certificates/abc123").contains("newStatus=ACTIVE"));
    }
}
