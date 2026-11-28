package pe.edu.pucp.tesis.spazia.integration.internal;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sondeo periódico de la bandeja de salida (SPEC-022 R12): cada réplica toma su lote con bloqueo que salta filas tomadas, así que
 * varias réplicas no envían la misma entrega. Se apaga por propiedad en las pruebas, que llaman al despachador directamente.
 * La pasada corre en un hilo propio: enviar a receptores lentos no puede ocupar el planificador que comparten alertas y barridos.
 * El ejecutor no es un bean para que Spring Boot conserve su planificador por defecto.
 */
@Component
@ConditionalOnProperty(name = "spazia.integration.webhook.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
class WebhookPoller {

    private static final Logger LOG = LoggerFactory.getLogger(WebhookPoller.class);

    private final WebhookDispatcher dispatcher;
    private final Clock clock;
    private final Duration shutdownWait;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("webhook-dispatch").factory());
    private volatile boolean stopping;

    WebhookPoller(WebhookDispatcher dispatcher, Clock clock, IntegrationSettings settings) {
        this.dispatcher = dispatcher;
        this.clock = clock;
        this.shutdownWait = settings.requestWait().plusSeconds(5);
    }

    @Scheduled(fixedDelayString = "${spazia.integration.webhook.poll-interval:10s}")
    void poll() {
        // Una sola pasada a la vez: si la anterior sigue enviando, esta vuelta no hace nada.
        if (stopping || !running.compareAndSet(false, true)) {
            return;
        }
        worker.execute(() -> {
            try {
                dispatcher.runOnce(clock.instant(), () -> !stopping);
            } catch (RuntimeException e) {
                LOG.warn("No se pudo completar la pasada de webhooks: {}", e.getClass().getSimpleName());
            } finally {
                running.set(false);
            }
        });
    }

    /** Apagado ordenado: termina y registra el envío en curso, no toma otro y no interrumpe salvo que agote su plazo. */
    @PreDestroy
    void close() {
        stopping = true;
        worker.shutdown();
        try {
            if (!worker.awaitTermination(shutdownWait.toMillis(), TimeUnit.MILLISECONDS)) {
                worker.shutdownNow();
            }
        } catch (InterruptedException e) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
