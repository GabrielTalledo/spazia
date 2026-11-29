package pe.edu.pucp.tesis.spazia.reporting.internal.uvi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** SPEC-028 R6 y R7 (FE-49): plazo agotado y dato inválido omiten la serie externa; la del respaldo se alinea al inicio de la hora. */
class HttpUviSourceTest {

    @Test
    @DisplayName("una respuesta que tarda más que el plazo o un IUV imposible no producen serie")
    void timeoutAndInvalidData() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.createContext("/bad", exchange -> {
            byte[] body = "{\"hourly\":{\"time\":[\"2026-03-02T10:00\"],\"uv_index\":[99]}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/ok", exchange -> {
            byte[] body = "{\"hourly\":{\"time\":[\"2026-03-02T12:00\"],\"uv_index\":[7.4]}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        // Con un hilo por petición, la lenta no retrasa a la otra.
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        try {
            String base = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
            assertThatThrownBy(() -> fetch("senamhi", base + "/slow")).isInstanceOf(HttpTimeoutException.class);
            assertThatThrownBy(() -> fetch("senamhi", base + "/bad")).isInstanceOf(IOException.class).hasMessageContaining("rango");
            assertThat(fetch("senamhi", base + "/ok")).containsOnlyKeys(12);
            // El respaldo fecha cada valor al final de la hora que promedia.
            assertThat(fetch("fallback", base + "/ok")).containsOnlyKeys(11);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("un cuerpo mayor que el tope se corta con error y no produce serie")
    void oversizedBodyIsRejected() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/huge", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            byte[] chunk = new byte[16 * 1024];
            Arrays.fill(chunk, (byte) ' ');
            try (var out = exchange.getResponseBody()) {
                for (int written = 0; written <= HttpUviSource.MAX_BODY_BYTES; written += chunk.length) {
                    out.write(chunk);
                }
            } catch (IOException e) {
                // El cliente cortó la respuesta al pasar el tope.
            }
        });
        server.start();
        try {
            String base = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
            assertThatThrownBy(() -> HttpUviSource.of("senamhi", base + "/huge", Duration.ofSeconds(3), JsonMapper.builder().build())
                    .orElseThrow().hourly(-12.0, -77.0, LocalDate.of(2026, 3, 2), ZoneId.of("America/Lima")))
                    .isInstanceOf(IOException.class).hasMessageContaining("demasiado grande");
        } finally {
            server.stop(0);
        }
    }

    private static Map<Integer, Double> fetch(String source, String url) throws Exception {
        return HttpUviSource.of(source, url, Duration.ofMillis(300), JsonMapper.builder().build()).orElseThrow()
                .hourly(-12.0, -77.0, LocalDate.of(2026, 3, 2), ZoneId.of("America/Lima"));
    }
}
