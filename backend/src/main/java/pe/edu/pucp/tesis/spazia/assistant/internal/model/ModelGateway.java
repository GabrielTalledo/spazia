package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.OptionalInt;
import java.util.function.DoubleSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Puerta única al proveedor (FE-74, SPEC-019 R10): reintentos con espera exponencial y azar que respetan {@code retry-after} (tope
 * 15 s) dentro de un plazo total, y cortacircuito por peticiones fallidas (3 en 60 s lo abren 60 s) con estado semiabierto de una
 * sola sonda. Los errores del cliente (parámetro rechazado) ni se reintentan ni abren el circuito; una credencial rechazada (401,
 * 403) deja el proveedor no disponible en el acto durante {@code credentialCooldown}, y luego admite una sonda. Sin proveedor
 * configurado no está disponible y rige el modo sin IA.
 */
public class ModelGateway {

    private static final Logger LOG = LoggerFactory.getLogger(ModelGateway.class);

    /** Política de reintentos; {@code maxTokensCeiling} acota el único reintento cuando el modelo agota la salida sin avanzar. */
    public record Policy(int maxAttempts, Duration baseDelay, Duration maxDelay, Duration maxRetryAfter, Duration deadline,
                         int maxTokensCeiling) {

        public static final Policy DEFAULT = new Policy(3, Duration.ofMillis(400), Duration.ofSeconds(5), Duration.ofSeconds(15),
                Duration.ofSeconds(45), 2000);
        public static final Policy SINGLE_ATTEMPT = new Policy(1, Duration.ZERO, Duration.ZERO, Duration.ZERO, Duration.ZERO, 0);
    }

    /** Espera inyectable para probar sin dormir. */
    public interface Sleeper {
        void sleep(Duration delay) throws InterruptedException;
    }

    private final ModelPort port;
    private final Clock clock;
    private final int failuresToOpen;
    private final Duration window;
    private final Duration openFor;
    private final Policy policy;
    private final DoubleSupplier random;
    private final Sleeper sleeper;
    private final MeterRegistry meters;
    private final Deque<Instant> failures = new ArrayDeque<>();
    private Instant openUntil = Instant.MIN;
    private Instant credentialBlockedUntil = Instant.MIN;
    private Duration credentialCooldown = Duration.ofMinutes(5);
    private boolean probing;

    /** Una sola tentativa por petición (narraciones de prueba y compatibilidad); el bean usa {@link Policy#DEFAULT}. */
    public ModelGateway(ModelPort port, Clock clock, int failuresToOpen, Duration window, Duration openFor, MeterRegistry meters) {
        this(port, clock, failuresToOpen, window, openFor, meters, Policy.SINGLE_ATTEMPT, Math::random,
                d -> Thread.sleep(d.toMillis()));
    }

    public ModelGateway(ModelPort port, Clock clock, int failuresToOpen, Duration window, Duration openFor, MeterRegistry meters,
            Policy policy, DoubleSupplier random, Sleeper sleeper) {
        this.port = port;
        this.clock = clock;
        this.failuresToOpen = failuresToOpen;
        this.window = window;
        this.openFor = openFor;
        this.policy = policy;
        this.random = random;
        this.sleeper = sleeper;
        this.meters = meters;
        Gauge.builder("spazia_ai_circuit_open", this, g -> g.circuitOpen() ? 1 : 0).register(meters);
    }

    public boolean configured() {
        return port != null;
    }

    /** Tiempo sin llamar al proveedor tras una credencial rechazada (la clave se rota en el almacén y se reinicia). */
    public synchronized void credentialCooldown(Duration cooldown) {
        this.credentialCooldown = cooldown;
    }

    /** Abierto mientras dura la espera, la credencial está rechazada o la única sonda semiabierta está en curso. */
    public synchronized boolean circuitOpen() {
        Instant now = clock.instant();
        return now.isBefore(openUntil) || now.isBefore(credentialBlockedUntil) || probing;
    }

    /** Verdadero mientras rige el bloqueo por credencial rechazada (estado de configuración, no de disponibilidad). */
    public synchronized boolean credentialRejected() {
        return clock.instant().isBefore(credentialBlockedUntil);
    }

    public boolean available() {
        return configured() && !circuitOpen();
    }

    /** Conteo exacto del proveedor si está disponible; vacío con el circuito abierto o sin proveedor. */
    public OptionalInt countTokens(ModelPort.ModelRequest request) {
        return available() ? port.countTokens(request) : OptionalInt.empty();
    }

    public ModelPort.ModelResponse complete(ModelPort.ModelRequest request) {
        admit();
        ModelPort.ModelUnavailable last;
        try {
            ModelPort.ModelResponse response = attempt(request);
            succeeded();
            return refillIfStalled(request, response);
        } catch (ModelPort.ModelUnavailable e) {
            last = e;
        } catch (RuntimeException e) {
            released();
            throw e;
        }
        if (last.countsForCircuit()) {
            failed();
        } else {
            released();
        }
        if (last.status() == 401 || last.status() == 403) {
            rejectCredential();
        }
        if (last.clientError()) {
            meters.counter("spazia_ai_provider_config_errors_total", "status", Integer.toString(last.status())).increment();
            LOG.error("El proveedor del asistente rechazó la petición por configuración (motivo {}, petición {})", last.getMessage(),
                    last.requestId());
        } else {
            LOG.warn("El proveedor del asistente no respondió (motivo {}, petición {})", last.getMessage(), last.requestId());
        }
        throw last;
    }

    private ModelPort.ModelResponse attempt(ModelPort.ModelRequest request) {
        Instant start = clock.instant();
        for (int attempt = 1;; attempt++) {
            try {
                return port.complete(request);
            } catch (ModelPort.ModelUnavailable e) {
                if (!e.retryable() || attempt >= policy.maxAttempts()) {
                    throw e;
                }
                Duration delay = backoff(attempt, e.retryAfter());
                if (Duration.between(start, clock.instant()).plus(delay).compareTo(policy.deadline()) > 0) {
                    throw e;
                }
                meters.counter("spazia_ai_retries_total", "reason", e.getMessage()).increment();
                LOG.info("Reintento {} del proveedor del asistente en {} ms ({})", attempt, delay.toMillis(), e.getMessage());
                try {
                    sleeper.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** {@code retry-after} manda con tope; si no hay, espera exponencial con azar completo. */
    Duration backoff(int attempt, Duration retryAfter) {
        if (retryAfter != null && !retryAfter.isNegative() && !retryAfter.isZero()) {
            return retryAfter.compareTo(policy.maxRetryAfter()) > 0 ? policy.maxRetryAfter() : retryAfter;
        }
        long exp = Math.min(policy.maxDelay().toMillis(), policy.baseDelay().toMillis() << Math.min(attempt - 1, 16));
        return Duration.ofMillis((long) (random.getAsDouble() * exp));
    }

    /**
     * Un único reintento con más margen (tope de la política) si el modelo agotó {@code max_tokens} sin texto ni herramienta, o
     * antes de pedir la primera herramienta del turno (SPEC-019 R11). Se suma el consumo de las dos llamadas.
     */
    private ModelPort.ModelResponse refillIfStalled(ModelPort.ModelRequest request, ModelPort.ModelResponse first) {
        int bigger = Math.min(policy.maxTokensCeiling(), request.maxOutputTokens() * 2);
        if (first.stopReason() != ModelPort.StopReason.MAX_TOKENS || bigger <= request.maxOutputTokens()
                || first.hasOutput() && !cutBeforeFirstTool(request, first)) {
            return first;
        }
        try {
            ModelPort.ModelResponse second = port.complete(request.withMaxOutputTokens(bigger));
            return new ModelPort.ModelResponse(second.content(), second.stopReason(), first.usage().plus(second.usage()),
                    second.model(), second.requestId(), second.effective());
        } catch (ModelPort.ModelUnavailable e) {
            return first;
        }
    }

    /** Chat con herramientas ofrecidas, sin ningún resultado todavía y sin pedir ninguna: lo escrito es solo un preámbulo. */
    private static boolean cutBeforeFirstTool(ModelPort.ModelRequest request, ModelPort.ModelResponse first) {
        return request.purpose() == ModelPort.Purpose.CHAT && !request.tools().isEmpty()
                && first.content().stream().noneMatch(ModelPort.ToolUse.class::isInstance)
                && request.messages().stream().flatMap(m -> m.content().stream())
                        .noneMatch(ModelPort.ToolOutput.class::isInstance);
    }

    private synchronized void admit() {
        if (port == null) {
            throw new ModelPort.ModelUnavailable("circuit_open", null);
        }
        Instant now = clock.instant();
        if (now.isBefore(openUntil) || now.isBefore(credentialBlockedUntil) || probing) {
            throw new ModelPort.ModelUnavailable("circuit_open", null);
        }
        if (!openUntil.equals(Instant.MIN) || !credentialBlockedUntil.equals(Instant.MIN)) {
            probing = true; // Semiabierto: esta petición es la única sonda.
        }
    }

    private synchronized void rejectCredential() {
        probing = false;
        credentialBlockedUntil = clock.instant().plus(credentialCooldown);
    }

    private synchronized void succeeded() {
        failures.clear();
        openUntil = Instant.MIN;
        credentialBlockedUntil = Instant.MIN;
        probing = false;
    }

    private synchronized void released() {
        probing = false;
    }

    private synchronized void failed() {
        Instant now = clock.instant();
        if (probing) {
            probing = false;
            openUntil = now.plus(openFor);
            LOG.warn("La sonda del proveedor del asistente falló: circuito abierto otros {} s", openFor.toSeconds());
            return;
        }
        failures.add(now);
        failures.removeIf(t -> t.isBefore(now.minus(window)));
        if (failures.size() >= failuresToOpen) {
            openUntil = now.plus(openFor);
            failures.clear();
            LOG.warn("Circuito del proveedor del asistente abierto {} s tras {} peticiones fallidas", openFor.toSeconds(), failuresToOpen);
        }
    }
}
