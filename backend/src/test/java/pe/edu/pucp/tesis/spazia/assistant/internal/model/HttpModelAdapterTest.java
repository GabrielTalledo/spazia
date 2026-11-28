package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import pe.edu.pucp.tesis.spazia.assistant.adapter.HttpModelAdapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Adaptador HTTP con servidor local: 5xx y tiempo agotado → ModelUnavailable; circuito tras 3 fallos; DPR-036 (R10, R12). */
class HttpModelAdapterTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private HttpModelAdapter adapter(int status, String body, long delayMs, AtomicReference<String> seen) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/messages", exchange -> {
            seen.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        String url = "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        return new HttpModelAdapter(new HttpModelAdapter.Settings(url, "m", "2023-06-01", "k", Duration.ofMillis(500)),
                JsonMapper.builder().build());
    }

    private static ModelPort.ModelRequest request() {
        return new ModelPort.ModelRequest("Instrucciones", List.of(new ModelPort.ToolDefinition("get_recommendations", "d",
                Map.of("type", "object"))), List.of(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER,
                        List.of(new ModelPort.Text("hola")))), 600, true);
    }

    @Test
    void parsesToolUseAndMarksTheStablePrefixForCache() throws IOException {
        AtomicReference<String> seen = new AtomicReference<>();
        ModelPort.ModelResponse response = adapter(200, """
                {"model":"m","stop_reason":"tool_use","content":[{"type":"tool_use","id":"c1","name":"get_recommendations",
                "input":{"space_id":"x"}}],"usage":{"input_tokens":30,"output_tokens":5,"cache_read_input_tokens":300}}""",
                0, seen).complete(request());

        assertThat(response.stopReason()).isEqualTo(ModelPort.StopReason.TOOL_USE);
        assertThat(response.content()).first().isInstanceOf(ModelPort.ToolUse.class);
        assertThat(response.usage().cacheReadTokens()).isEqualTo(300);
        assertThat(seen.get()).contains("\"cache_control\"").contains("\"max_tokens\":600");
    }

    @Test
    void serverErrorAndTimeoutBecomeModelUnavailable() throws IOException {
        assertThatThrownBy(() -> adapter(503, "{}", 0, new AtomicReference<>()).complete(request()))
                .isInstanceOf(ModelPort.ModelUnavailable.class).hasMessage("http_503");
        stop();
        assertThatThrownBy(() -> adapter(200, "{}", 2000, new AtomicReference<>()).complete(request()))
                .isInstanceOf(ModelPort.ModelUnavailable.class);
    }

    @Test
    void circuitOpensAfterThreeFailuresAndStopsCallingTheProvider() {
        AtomicInteger calls = new AtomicInteger();
        ModelPort failing = r -> {
            calls.incrementAndGet();
            throw new ModelPort.ModelUnavailable("http_500", null);
        };
        ModelGateway gateway = new ModelGateway(failing, Clock.systemUTC(), 3, Duration.ofSeconds(60), Duration.ofSeconds(60),
                new SimpleMeterRegistry());

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> gateway.complete(request())).isInstanceOf(ModelPort.ModelUnavailable.class);
        }

        assertThat(gateway.available()).isFalse();
        assertThatThrownBy(() -> gateway.complete(request())).hasMessage("circuit_open");
        assertThat(calls).hasValue(3);
    }

    @Test
    void scriptedProviderIsRefusedOutsideTestAndLocalProfiles() {
        assertThatThrownBy(() -> ModelConfig.requireNonProduction(new String[] {"prod"})).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ModelConfig.requireNonProduction(new String[] {"test", "prod"}))
                .isInstanceOf(IllegalStateException.class);
        ModelConfig.requireNonProduction(new String[] {"test"});
    }
}
