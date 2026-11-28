package pe.edu.pucp.tesis.spazia.integration.internal;

import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.integration.WebhookDisabled;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/**
 * Despachador de la bandeja de salida (SPEC-022 R11 a R14; D-44): firma con HMAC-SHA256, envía a la IP validada en el momento de
 * conectar, reintenta con espera creciente y variación, y marca {@code dead} tras el último intento. Diez entregas muertas seguidas
 * deshabilitan el webhook y avisan al administrador. Un destino bloqueado no se reintenta.
 */
@Component
class WebhookDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(WebhookDispatcher.class);
    private static final int BATCH = 20;

    private final WebhookStore store;
    private final DestinationGuard guard;
    private final WebhookTransport transport;
    private final SecretCipher cipher;
    private final IntegrationSettings settings;
    private final FeatureSwitches switches;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<MeterRegistry> meters;
    private final Clock clock;

    WebhookDispatcher(WebhookStore store, DestinationGuard guard, WebhookTransport transport, SecretCipher cipher,
                      IntegrationSettings settings, FeatureSwitches switches, TransactionTemplate tx,
                      ApplicationEventPublisher events, ObjectProvider<MeterRegistry> meters, Clock clock) {
        this.store = store;
        this.guard = guard;
        this.transport = transport;
        this.cipher = cipher;
        this.settings = settings;
        this.switches = switches;
        this.tx = tx;
        this.events = events;
        this.meters = meters;
        this.clock = clock;
    }

    /** Envía las entregas vencidas a {@code now}; devuelve cuántas intentó. */
    int runOnce(Instant now) {
        if (!switches.isEnabled(FeatureSwitch.WEBHOOKS)) {
            return 0;
        }
        long lease = settings.requestWait().toSeconds() * 3 + 30;
        List<WebhookStore.Delivery> due = tx.execute(s -> store.lease(now, BATCH, lease));
        for (WebhookStore.Delivery d : due) {
            try {
                attempt(d, now);
            } catch (RuntimeException e) {
                LOG.warn("No se pudo procesar la entrega {}: {}", d.id(), e.getClass().getSimpleName());
            }
        }
        return due.size();
    }

    private void attempt(WebhookStore.Delivery d, Instant now) {
        Optional<WebhookStore.Hook> hook = store.find(d.spaceId(), d.webhookId());
        if (hook.isEmpty() || !"active".equals(hook.get().status())) {
            return;
        }
        int attempt = d.attempts() + 1;
        long started = System.nanoTime();
        WebhookTransport.Outcome outcome = send(d, hook.get(), now);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        boolean blocked = "blocked_destination".equals(outcome.error());
        String state = outcome.delivered() ? "delivered"
                : blocked || attempt >= settings.maxAttempts() ? "dead" : "retrying";
        Instant next = "retrying".equals(state) ? now.plus(jittered(settings.backoffAfter(attempt))) : now;
        tx.executeWithoutResult(s -> {
            store.recordAttempt(d, attempt, now, outcome.status(), outcome.delivered() ? null : outcome.error(), ms, state, next);
            if (outcome.delivered()) {
                store.markSuccess(d.spaceId(), d.webhookId(), now);
            } else if ("dead".equals(state)) {
                store.markDead(d.spaceId(), d.webhookId(), settings.disableAfterDead()).ifPresent(n -> disabled(d, n, now));
            }
        });
        MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            registry.counter("spazia_webhook_deliveries_total", "outcome", outcome.delivered() ? "delivered" : state).increment();
            registry.timer("spazia_webhook_delivery_seconds").record(Duration.ofMillis(ms));
        }
    }

    private WebhookTransport.Outcome send(WebhookStore.Delivery d, WebhookStore.Hook hook, Instant now) {
        DestinationGuard.Destination dest;
        try {
            dest = guard.check(hook.url());
        } catch (DestinationGuard.Blocked e) {
            return new WebhookTransport.Outcome(null, "blocked_destination");
        }
        byte[] body = d.payload().getBytes(StandardCharsets.UTF_8);
        long ts = now.getEpochSecond();
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/cloudevents+json; charset=utf-8");
        headers.put("User-Agent", "Spazia-Webhooks/1");
        headers.put("Webhook-Id", d.id().toString());
        headers.put("Webhook-Timestamp", Long.toString(ts));
        headers.put("Webhook-Signature", WebhookSigner.sign(cipher.decrypt(hook.id(), hook.secret()), ts, body));
        return transport.post(dest, headers, body);
    }

    private void disabled(WebhookStore.Delivery d, int failures, Instant now) {
        events.publishEvent(new WebhookDisabled(d.webhookId(), d.spaceId(), failures, now));
        events.publishEvent(new AuditRequested("webhook.disabled", "webhook", d.webhookId(), d.spaceId(), null,
                Map.of("consecutive_failures", failures)));
    }

    private Duration jittered(Duration base) {
        double factor = 1 + ThreadLocalRandom.current().nextDouble(-settings.jitter(), settings.jitter());
        return Duration.ofMillis(Math.round(base.toMillis() * factor));
    }
}
