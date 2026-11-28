package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static pe.edu.pucp.tesis.spazia.integration.internal.PublicApiFlowTest.as;
import static pe.edu.pucp.tesis.spazia.integration.internal.PublicApiFlowTest.write;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Regresiones de webhooks (SPEC-022 R12, R14, R18; §2.1 A): pausar y borrar, entregas de webhooks inactivos, apartado de una en una,
 * fallas internas que cuentan como intento, purga de originales reenviadas, destinos con formas poco comunes y borrado atómico.
 */
@SpringBootTest(properties = "spazia.integration.webhook.dispatcher.enabled=false")
@AutoConfigureMockMvc
class WebhookHardeningTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    WebhookOutbox outbox;

    @Autowired
    WebhookDispatcher dispatcher;

    @Autowired
    TransactionTemplate tx;

    @MockitoSpyBean
    AdminAccess access;

    @MockitoBean
    DestinationGuard.HostResolver resolver;

    @MockitoBean
    WebhookTransport transport;

    private UUID admin;
    private UUID space;

    @BeforeEach
    void setUp() throws Exception {
        doReturn(true).when(access).totpRecent(any());
        when(resolver.resolve(anyString())).thenReturn(new InetAddress[] {InetAddress.getByName("93.184.216.34")});
        when(transport.post(any(), any(), any())).thenReturn(WebhookTransport.Outcome.ok(204));
        admin = PublicApiFlowTest.user(jdbc, "admin");
        space = PublicApiFlowTest.space(jdbc, "active");
        jdbc.sql("DELETE FROM webhook_delivery_attempt").update();
        jdbc.sql("DELETE FROM webhook_delivery").update();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder b, String body) throws Exception {
        return mvc.perform(write(b, body).with(as(admin, "admin"))).andReturn().getResponse();
    }

    private String base() {
        return "/api/v1/spaces/" + space + "/webhooks";
    }

    private String hook() throws Exception {
        String body = "{\"url\":\"https://hooks.example.com/%s\",\"event_types\":[\"alert.opened\"]}".formatted(UUID.randomUUID());
        return JSON.readTree(send(post(base()), body).getContentAsString()).path("webhook_id").asString();
    }

    private void publish() {
        outbox.publish(space, "alert.opened", UUID.randomUUID(), "alert/x", Instant.now(),
                Map.of("alert_id", UUID.randomUUID().toString()));
    }

    private List<Map<String, Object>> deliveries() {
        return jdbc.sql("SELECT webhook_delivery_id, state, attempts, last_error, next_attempt_at, redelivery_of "
                + "FROM webhook_delivery WHERE space_id = ? ORDER BY created_at").param(space).query().listOfRows();
    }

    private static Instant soon() {
        return Instant.now().plusSeconds(1);
    }

    @Test
    void pausedWebhookIsNotLeasedCannotBeRedeliveredPausesWithoutDnsAndCanBeDeleted() throws Exception {
        String id = hook();
        publish();
        assertThat(dispatcher.runOnce(soon())).isEqualTo(1);
        publish();
        assertThat(send(delete(base() + "/" + id), null).getStatus()).isEqualTo(409);
        when(resolver.resolve(anyString())).thenThrow(new UnknownHostException("dns"));
        assertThat(send(patch(base() + "/" + id), "{\"status\":\"paused\"}").getStatus()).isEqualTo(200);
        assertThat(send(patch(base() + "/" + id), "{\"status\":\"active\"}").getStatus()).isEqualTo(400);
        Object before = deliveries().get(1).get("next_attempt_at");
        assertThat(dispatcher.runOnce(soon())).isZero();
        assertThat(deliveries().get(1).get("next_attempt_at")).isEqualTo(before);
        Object delivered = deliveries().get(0).get("webhook_delivery_id");
        assertThat(send(post(base() + "/" + id + "/deliveries/" + delivered + "/redeliver"), null).getStatus()).isEqualTo(409);
        assertThat(send(delete(base() + "/" + id), null).getStatus()).isEqualTo(204);
        assertThat(deliveries()).isEmpty();
    }

    @Test
    void eachDeliveryIsLeasedAloneAndSignedWithTheTimeOfItsOwnAttempt() throws Exception {
        hook();
        publish();
        publish();
        List<Long> stamps = new ArrayList<>();
        List<Integer> leasedAhead = new ArrayList<>();
        when(transport.post(any(), any(), any())).thenAnswer(inv -> {
            Map<String, String> headers = inv.getArgument(1);
            stamps.add(Long.parseLong(headers.get("Webhook-Timestamp")));
            leasedAhead.add(jdbc.sql("SELECT count(*) FROM webhook_delivery WHERE space_id = ? AND state = 'pending' "
                    + "AND next_attempt_at > now() + interval '20 seconds'").param(space).query(Integer.class).single());
            Thread.sleep(1_100);
            return WebhookTransport.Outcome.ok(204);
        });
        assertThat(dispatcher.runOnce(soon())).isEqualTo(2);
        assertThat(leasedAhead).containsExactly(1, 1);
        assertThat(stamps.get(1)).isGreaterThan(stamps.get(0));
    }

    @Test
    void anUnreadableSecretCountsAttemptsAndEndsDead() throws Exception {
        hook();
        jdbc.sql("UPDATE webhook SET secret_ciphertext = decode(repeat('00', 60), 'hex') WHERE space_id = ?").param(space).update();
        publish();
        Instant now = soon();
        for (int i = 0; i < 4; i++) {
            assertThat(dispatcher.runOnce(now)).isEqualTo(1);
            now = now.plusSeconds(3_600);
        }
        assertThat(deliveries()).singleElement().satisfies(d -> {
            assertThat(d.get("state")).isEqualTo("dead");
            assertThat(d.get("attempts")).isEqualTo(4);
            assertThat(d.get("last_error")).isEqualTo("connection");
        });
    }

    @Test
    void purgingAnOriginalWithTwoRedeliveriesKeepsTheirMark() throws Exception {
        String id = hook();
        publish();
        dispatcher.runOnce(soon());
        Object original = deliveries().get(0).get("webhook_delivery_id");
        for (int i = 0; i < 2; i++) {
            assertThat(send(post(base() + "/" + id + "/deliveries/" + original + "/redeliver"), null).getStatus()).isEqualTo(202);
        }
        assertThat(jdbc.sql("DELETE FROM webhook_delivery WHERE space_id = ? AND webhook_delivery_id = ?").param(space)
                .param(original).update()).isEqualTo(1);
        assertThat(deliveries()).hasSize(2).allSatisfy(d -> assertThat(d.get("redelivery_of")).isEqualTo(original));
    }

    @Test
    void ipv4CompatibleAddressesStayBlockedAndTrailingDotIsDroppedAfterResolving() throws Exception {
        assertThat(DestinationGuard.isPublic(InetAddress.getByName("::10.0.0.1"))).isFalse();
        assertThat(DestinationGuard.isPublic(InetAddress.getByName("::7f00:1"))).isFalse();
        DestinationGuard guard = new DestinationGuard(host -> host.contains(":") ? InetAddress.getAllByName(host)
                : new InetAddress[] {InetAddress.getByName(host.startsWith("interno") ? "10.0.0.5" : "93.184.216.34")});
        assertThat(guard.check("https://hooks.example.com./x").host()).isEqualTo("hooks.example.com");
        assertThat(guard.check("https://[2606:4700::1111]/x").host()).isEqualTo("2606:4700::1111");
        assertThatThrownBy(() -> guard.check("https://interno.example.com./x")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThatThrownBy(() -> guard.check("https://[::10.0.0.1]/x")).isInstanceOf(DestinationGuard.Blocked.class);
        assertThatThrownBy(() -> guard.check("https://[::ffff:127.0.0.1]/x")).isInstanceOf(DestinationGuard.Blocked.class);
    }

    @Test
    void deletingWhileADeliveryIsBeingQueuedWaitsForItAndAnswers409() throws Exception {
        String id = hook();
        CompletableFuture<Integer> status = new CompletableFuture<>();
        tx.executeWithoutResult(s -> {
            publish();
            Thread.ofPlatform().start(() -> {
                try {
                    status.complete(send(delete(base() + "/" + id), null).getStatus());
                } catch (Exception e) {
                    status.completeExceptionally(e);
                }
            });
            // Da tiempo a que el borrado llegue a la base mientras la entrega sigue sin confirmar.
            assertThatThrownBy(() -> status.get(1, TimeUnit.SECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);
        });
        assertThat(status.get(10, TimeUnit.SECONDS)).isEqualTo(409);
        assertThat(deliveries()).hasSize(1);
    }
}
