package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Reintentos con tope de retry-after, errores del cliente sin reintento y sonda única semiabierta (SPEC-019 R10, CAMBIO-008). */
class ModelResilienceTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T12:00:00Z"));
    private final List<Duration> waits = new ArrayList<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final Deque<ModelPort.ModelUnavailable> failures = new ArrayDeque<>();

    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    private final ModelGateway gateway = new ModelGateway(request -> {
        calls.incrementAndGet();
        ModelPort.ModelUnavailable next = failures.poll();
        if (next != null) {
            throw next;
        }
        return new ModelPort.ModelResponse(List.of(new ModelPort.Text("ok")), ModelPort.StopReason.END_TURN,
                new ModelPort.Usage(1, 1, 0, 0), "m");
    }, clock, 3, Duration.ofSeconds(60), Duration.ofSeconds(60), new SimpleMeterRegistry(), ModelGateway.Policy.DEFAULT,
            () -> 0.5, waits::add);

    private static ModelPort.ModelRequest request() {
        return new ModelPort.ModelRequest("s", List.of(), List.of(), 100, false);
    }

    @Test
    void preambleCutBeforeTheFirstToolIsRetriedOnceButACutAfterAToolResultIsKept() {
        List<Integer> budgets = new ArrayList<>();
        ModelGateway cut = new ModelGateway(request -> {
            budgets.add(request.maxOutputTokens());
            return new ModelPort.ModelResponse(List.of(new ModelPort.Text("Voy a consultar")), ModelPort.StopReason.MAX_TOKENS,
                    new ModelPort.Usage(10, 5, 0, 0), "m");
        }, clock, 3, Duration.ofSeconds(60), Duration.ofSeconds(60), new SimpleMeterRegistry(), ModelGateway.Policy.DEFAULT,
                () -> 0.5, waits::add);
        List<ModelPort.ToolDefinition> tools = List.of(new ModelPort.ToolDefinition("t", "d", Map.of("type", "object")));
        ModelPort.ModelMessage question = new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER, List.of(new ModelPort.Text("q")));
        ModelPort.ModelMessage result = new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER,
                List.of(new ModelPort.ToolOutput("c1", "{}", false)));

        ModelPort.ModelResponse first = cut.complete(chat(tools, List.of(question)));
        ModelPort.ModelResponse later = cut.complete(chat(tools, List.of(question, result)));

        assertThat(budgets).containsExactly(600, 1200, 600);
        assertThat(first.usage()).isEqualTo(new ModelPort.Usage(20, 10, 0, 0));
        assertThat(later.usage()).isEqualTo(new ModelPort.Usage(10, 5, 0, 0));
    }

    private static ModelPort.ModelRequest chat(List<ModelPort.ToolDefinition> tools, List<ModelPort.ModelMessage> messages) {
        return new ModelPort.ModelRequest("s", tools, messages, 600, false, ModelPort.Purpose.CHAT, "u", 0);
    }

    private static ModelPort.ModelUnavailable http(int status, Duration retryAfter) {
        return new ModelPort.ModelUnavailable("http_" + status, null, status, retryAfter, "req_x");
    }

    @Test
    void transientErrorsAreRetriedHonouringRetryAfterWithItsCeiling() {
        failures.add(http(529, null));
        failures.add(http(429, Duration.ofSeconds(90)));

        gateway.complete(request());

        assertThat(calls).hasValue(3);
        assertThat(waits).containsExactly(Duration.ofMillis(200), Duration.ofSeconds(15));
    }

    @Test
    void clientErrorsAreNotRetriedAndOnlyARejectedKeyStopsTheCalls() {
        for (int i = 0; i < 3; i++) {
            failures.add(http(400, null));
            assertThatThrownBy(() -> gateway.complete(request())).hasMessage("http_400");
        }
        assertThat(calls).hasValue(3);
        assertThat(gateway.available()).isTrue();

        failures.add(http(401, null));
        assertThatThrownBy(() -> gateway.complete(request())).hasMessage("http_401");

        assertThat(calls).hasValue(4);
        assertThat(gateway.credentialRejected()).isTrue();
        assertThatThrownBy(() -> gateway.complete(request())).hasMessage("circuit_open");
    }

    @Test
    void afterTheOpenPeriodASingleFailedProbeReopensTheCircuit() {
        for (int i = 0; i < 9; i++) {
            failures.add(http(500, null));
        }
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> gateway.complete(request())).hasMessage("http_500");
        }
        assertThat(gateway.available()).isFalse();

        now.set(now.get().plusSeconds(61));
        failures.add(http(500, null));
        failures.add(http(500, null));
        failures.add(http(500, null));
        assertThatThrownBy(() -> gateway.complete(request())).hasMessage("http_500");

        assertThat(gateway.available()).isFalse();
        now.set(now.get().plusSeconds(61));
        failures.clear();
        gateway.complete(request());
        assertThat(gateway.available()).isTrue();
    }
}
