package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.SnapshotQuotaHalfReached;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import pe.edu.pucp.tesis.spazia.occupancy.DriftSuspected;
import pe.edu.pucp.tesis.spazia.scheduling.TaskRunFinished;

/** SPEC-024 §2.1 F, INV-10: deriva, mitad de cuota y respaldo fallido avisan al administrador una vez por origen. */
@SpringBootTest
class CountingNoticesTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    NotificationChannel channel;
    @Autowired
    EmailDispatcher dispatcher;

    @Test
    @DisplayName("INV-10: con el correo caído el aviso está en la plataforma; un aviso por episodio, por cuota y por respaldo fallido")
    void oneNoticePerSourceEvenWithMailDown() {
        NotificationFixture fx = new NotificationFixture(jdbc);
        fx.isolateQueue();
        InMemoryEmailChannel mail = (InMemoryEmailChannel) channel;
        mail.down(true);
        UUID space = fx.space();
        UUID admin = fx.person("admin");
        UUID operator = fx.person("operator", space);
        fx.consent(admin, true, Instant.now().minusSeconds(60));
        Instant at = Instant.now();
        DriftSuspected drift = new DriftSuspected(UUID.randomUUID(), space, "confidence", 0.8, 0.6, at);
        SnapshotQuotaHalfReached quota = new SnapshotQuotaHalfReached(operator, space, "hour", at);
        TaskRunFinished failed = run("failed");

        publish(drift);
        publish(drift);
        publish(quota);
        publish(failed);
        publish(failed);
        publish(run("succeeded"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(count(admin, "platform")).isEqualTo(3);
            assertThat(count(admin, "email")).isEqualTo(3);
        });
        dispatcher.dispatch(Instant.now().plusSeconds(1), 80);
        assertThat(count(admin, "platform")).isEqualTo(3);
        assertThat(count(operator, "platform")).isZero();
        assertThat(jdbc.sql("SELECT payload->>'title' FROM notification WHERE recipient_id = ? AND channel = 'platform' ORDER BY 1")
                .param(admin).query(String.class).list())
                .containsExactly("Falló la copia de seguridad", "Posible pérdida de precisión del conteo",
                        "Uso elevado de la vista instantánea");
        mail.down(false);
        fx.isolateQueue();
    }

    private static TaskRunFinished run(String status) {
        return new TaskRunFinished(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), "dump", status, Instant.now(), Instant.now());
    }

    private void publish(Object event) {
        new TransactionTemplate(transactions).executeWithoutResult(s -> events.publishEvent(event));
    }

    private long count(UUID person, String channelName) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE recipient_id = ? AND channel = ?").param(person).param(channelName)
                .query(Long.class).single();
    }
}
