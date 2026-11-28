package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Un receptor lento no detiene las demás tareas programadas (SPEC-022 R12): el sondeo envía en su propio hilo, sin pasadas
 * solapadas y al apagar espera el envío en curso sin tomar otro. El contexto se descarta al final porque aquí el sondeo está encendido.
 */
@SpringBootTest(properties = {"spazia.integration.webhook.dispatcher.enabled=true", "spazia.integration.webhook.poll-interval=100ms"})
@DirtiesContext
class WebhookPollerIsolationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TaskScheduler scheduler;

    @Autowired
    WebhookStore store;

    @Autowired
    SecretCipher cipher;

    @Autowired
    WebhookPoller poller;

    @MockitoBean
    DestinationGuard.HostResolver resolver;

    @MockitoBean
    WebhookTransport transport;

    @Test
    void aSlowReceiverNeitherStopsOtherScheduledTasksNorOverlapsPasses() throws Exception {
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger sends = new AtomicInteger();
        when(resolver.resolve(anyString())).thenReturn(new InetAddress[] {InetAddress.getByName("93.184.216.34")});
        when(transport.post(any(), any(), any())).thenAnswer(inv -> {
            sends.incrementAndGet();
            sending.countDown();
            release.await(20, TimeUnit.SECONDS);
            return WebhookTransport.Outcome.ok(204);
        });
        UUID space = PublicApiFlowTest.space(jdbc, "active");
        UUID hook = UUID.randomUUID();
        store.insert(hook, space, "https://hooks.example.com/" + hook, java.util.List.of("alert.opened"), null,
                cipher.encrypt(hook, SecretCipher.newSecret()));
        UUID first = store.enqueue(space, hook, UUID.randomUUID(), "alert.opened", "{}", null, Instant.EPOCH).orElseThrow();
        UUID second = store.enqueue(space, hook, UUID.randomUUID(), "alert.opened", "{}", null, Instant.EPOCH.plusSeconds(1))
                .orElseThrow();
        ScheduledFuture<?> probe = null;
        try {
            assertThat(sending.await(15, TimeUnit.SECONDS)).isTrue();
            AtomicInteger ticks = new AtomicInteger();
            probe = scheduler.scheduleWithFixedDelay(ticks::incrementAndGet, Duration.ofMillis(100));
            Thread.sleep(1_500);
            assertThat(ticks.get()).isGreaterThanOrEqualTo(5);
            assertThat(sends.get()).isEqualTo(1);

            Thread closing = Thread.ofPlatform().start(poller::close);
            assertThat(closing.join(Duration.ofMillis(500))).isFalse();
            release.countDown();
            assertThat(closing.join(Duration.ofSeconds(10))).isTrue();
            assertThat(store.delivery(space, hook, first).orElseThrow().state()).isEqualTo("delivered");
            assertThat(store.delivery(space, hook, second).orElseThrow().attempts()).isZero();
            assertThat(sends.get()).isEqualTo(1);
        } finally {
            if (probe != null) {
                probe.cancel(false);
            }
            release.countDown();
        }
    }
}
