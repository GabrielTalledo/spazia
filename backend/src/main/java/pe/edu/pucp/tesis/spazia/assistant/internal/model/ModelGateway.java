package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Puerta única al proveedor con cortacircuito (FE-74, SPEC-019 R10): 3 fallos en 60 s lo abren 60 s. Sin proveedor configurado no
 * está disponible y rige el modo sin IA.
 */
public class ModelGateway {

    private final ModelPort port;
    private final Clock clock;
    private final int failuresToOpen;
    private final Duration window;
    private final Duration openFor;
    private final Deque<Instant> failures = new ArrayDeque<>();
    private Instant openUntil = Instant.MIN;

    public ModelGateway(ModelPort port, Clock clock, int failuresToOpen, Duration window, Duration openFor, MeterRegistry meters) {
        this.port = port;
        this.clock = clock;
        this.failuresToOpen = failuresToOpen;
        this.window = window;
        this.openFor = openFor;
        Gauge.builder("spazia_ai_circuit_open", this, g -> g.circuitOpen() ? 1 : 0).register(meters);
    }

    public boolean configured() {
        return port != null;
    }

    public synchronized boolean circuitOpen() {
        return clock.instant().isBefore(openUntil);
    }

    public boolean available() {
        return configured() && !circuitOpen();
    }

    public ModelPort.ModelResponse complete(ModelPort.ModelRequest request) {
        if (!available()) {
            throw new ModelPort.ModelUnavailable("circuit_open", null);
        }
        try {
            ModelPort.ModelResponse response = port.complete(request);
            synchronized (this) {
                failures.clear();
            }
            return response;
        } catch (ModelPort.ModelUnavailable e) {
            failed();
            throw e;
        }
    }

    private synchronized void failed() {
        Instant now = clock.instant();
        failures.add(now);
        failures.removeIf(t -> t.isBefore(now.minus(window)));
        if (failures.size() >= failuresToOpen) {
            openUntil = now.plus(openFor);
            failures.clear();
        }
    }
}
