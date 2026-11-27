package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** D-17, ADR-0016: el adaptador de correo con un doble HTTP local; la clave se pide una sola vez y un 5xx es un fallo reintentable. */
class ResendEmailChannelTest {

    @Test
    @DisplayName("D-17: envía JSON con la clave del almacén de parámetros y convierte una respuesta 503 en fallo de entrega")
    void sendsWithKeyAndReportsProviderFailure() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        List<String> auth = new ArrayList<>();
        List<JsonNode> bodies = new ArrayList<>();
        AtomicInteger status = new AtomicInteger(200);
        AtomicInteger keyReads = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/emails", ex -> {
            auth.add(ex.getRequestHeaders().getFirst("Authorization"));
            bodies.add(json.readTree(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            ex.sendResponseHeaders(status.get(), -1);
            ex.close();
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/emails");
            ResendEmailChannel channel = new ResendEmailChannel(HttpClient.newHttpClient(), endpoint, "avisos@dominio.test", () -> {
                keyReads.incrementAndGet();
                return "clave-de-prueba";
            }, json);

            channel.send(new NotificationChannel.Message("persona@example.test", "Spazia: tienes un aviso nuevo", "Revisa la plataforma"));
            status.set(503);
            assertThatThrownBy(() -> channel.send(new NotificationChannel.Message("persona@example.test", "Asunto", "Texto")))
                    .isInstanceOf(NotificationChannel.DeliveryFailed.class).hasMessageContaining("503");

            assertThat(auth).containsOnly("Bearer clave-de-prueba");
            assertThat(keyReads.get()).isEqualTo(1);
            assertThat(bodies.get(0).path("to").get(0).asString()).isEqualTo("persona@example.test");
            assertThat(bodies.get(0).path("from").asString()).isEqualTo("avisos@dominio.test");
        } finally {
            server.stop(0);
        }
    }
}
