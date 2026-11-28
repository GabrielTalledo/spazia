package pe.edu.pucp.tesis.spazia.integration.internal;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sondeo periódico de la bandeja de salida (SPEC-022 R12): cada réplica toma su lote con bloqueo que salta filas tomadas, así que
 * varias réplicas no envían la misma entrega. Se apaga por propiedad en las pruebas, que llaman al despachador directamente.
 */
@Component
@ConditionalOnProperty(name = "spazia.integration.webhook.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
class WebhookPoller {

    private final WebhookDispatcher dispatcher;
    private final Clock clock;

    WebhookPoller(WebhookDispatcher dispatcher, Clock clock) {
        this.dispatcher = dispatcher;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${spazia.integration.webhook.poll-interval:10s}")
    void poll() {
        dispatcher.runOnce(clock.instant());
    }
}
