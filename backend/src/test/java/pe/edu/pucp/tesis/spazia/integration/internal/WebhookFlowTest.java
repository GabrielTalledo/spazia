package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static pe.edu.pucp.tesis.spazia.integration.internal.PublicApiFlowTest.as;
import static pe.edu.pucp.tesis.spazia.integration.internal.PublicApiFlowTest.write;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Flujo de webhooks contra la base (SPEC-022 §3 R10 a R17): anti-SSRF al guardar y al enviar, idempotencia del evento, reintentos
 * con espera creciente hasta {@code delivered}, redirección y DNS cambiado sin seguirlos, firma verificable y reenvío con el
 * mismo {@code event_id}.
 */
@SpringBootTest(properties = "spazia.integration.webhook.dispatcher.enabled=false")
@AutoConfigureMockMvc
class WebhookFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    WebhookOutbox outbox;

    @Autowired
    PublicReadModel reads;

    @Autowired
    WebhookDispatcher dispatcher;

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
        when(resolver.resolve(anyString())).thenAnswer(inv -> ((String) inv.getArgument(0)).endsWith(".example.com")
                ? new InetAddress[] {InetAddress.getByName("93.184.216.34")} : InetAddress.getAllByName(inv.getArgument(0)));
        when(resolver.resolve("interno.example.com")).thenReturn(new InetAddress[] {InetAddress.getByName("10.0.0.7")});
        admin = PublicApiFlowTest.user(jdbc, "admin");
        space = PublicApiFlowTest.space(jdbc, "active");
        jdbc.sql("DELETE FROM webhook_delivery_attempt").update();
        jdbc.sql("DELETE FROM webhook_delivery").update();
    }

    private MockHttpServletResponse create(String url) throws Exception {
        String body = "{\"url\":\"%s\",\"event_types\":[\"alert.opened\"]}".formatted(url);
        return mvc.perform(write(post("/api/v1/spaces/" + space + "/webhooks"), body).with(as(admin, "admin"))).andReturn()
                .getResponse();
    }

    private Map<String, Object> delivery() {
        return jdbc.sql("SELECT state, attempts, last_error, next_attempt_at, last_attempt_at, event_id FROM webhook_delivery "
                + "WHERE space_id = ? ORDER BY created_at LIMIT 1").param(space).query().singleRow();
    }

    @Test
    void rejectsPrivateDestinationsAndRequiresAdmin() throws Exception {
        MockHttpServletResponse blocked = create("https://interno.example.com/hook");
        assertThat(blocked.getStatus()).isEqualTo(400);
        assertThat(blocked.getContentAsString()).contains("destination_not_allowed");
        assertThat(create("https://169.254.169.254/latest").getStatus()).isEqualTo(400);
        assertThat(create("http://hooks.example.com/x").getStatus()).isEqualTo(400);
        UUID operator = PublicApiFlowTest.user(jdbc, "operator");
        assertThat(mvc.perform(write(post("/api/v1/spaces/" + space + "/webhooks"), "{}").with(as(operator, "operator")))
                .andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void sameDomainEventTwiceCreatesOneDeliveryAndRetriesUntilDelivered() throws Exception {
        JsonNode hook = JSON.readTree(create("https://hooks.example.com/spazia").getContentAsString());
        String secret = hook.path("secret").asString();
        assertThat(secret).startsWith("whsec_");
        WebhookOutboxListener listener = new WebhookOutboxListener(outbox, reads);
        AlertChanged alert = new AlertChanged(UUID.randomUUID(), space, null, "opened", "open", "high",
                Instant.parse("2026-11-28T10:00:00Z"), false);
        listener.on(alert);
        listener.on(alert);
        assertThat(jdbc.sql("SELECT count(*) FROM webhook_delivery WHERE space_id = ?").param(space).query(Integer.class).single())
                .isEqualTo(1);

        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        AtomicReference<byte[]> sent = new AtomicReference<>();
        int[] calls = {0};
        when(transport.post(any(), any(), any())).thenAnswer(inv -> {
            headers.set(inv.getArgument(1));
            sent.set(inv.getArgument(2));
            return ++calls[0] <= 3 ? new WebhookTransport.Outcome(500, "http_status") : WebhookTransport.Outcome.ok(204);
        });
        Instant now = Instant.now().plusSeconds(1);
        long[] minimum = {54, 270, 1620};
        for (int i = 0; i < 3; i++) {
            assertThat(dispatcher.runOnce(now)).isEqualTo(1);
            Map<String, Object> row = delivery();
            assertThat(row.get("state")).isEqualTo("retrying");
            Instant next = ((java.sql.Timestamp) row.get("next_attempt_at")).toInstant();
            assertThat(Duration.between(now, next).toSeconds()).isBetween(minimum[i], Math.round(minimum[i] / 0.9 * 1.1));
            now = next.plusSeconds(1);
        }
        assertThat(dispatcher.runOnce(now)).isEqualTo(1);
        Map<String, Object> done = delivery();
        assertThat(done.get("state")).isEqualTo("delivered");
        assertThat(done.get("attempts")).isEqualTo(4);
        String timestamp = headers.get().get("Webhook-Timestamp");
        assertThat(headers.get().get("Webhook-Signature")).isEqualTo(WebhookSigner.sign(secret, Long.parseLong(timestamp), sent.get()));
        JsonNode event = JSON.readTree(new String(sent.get(), StandardCharsets.UTF_8));
        assertThat(event.path("specversion").asString()).isEqualTo("1.0");
        assertThat(event.path("type").asString()).isEqualTo("pe.edu.pucp.spazia.alert.opened.v1");
        assertThat(event.path("id").asString()).isEqualTo(done.get("event_id").toString());

        String webhookId = hook.path("webhook_id").asString();
        String deliveryId = jdbc.sql("SELECT webhook_delivery_id::text FROM webhook_delivery WHERE space_id = ?").param(space)
                .query(String.class).single();
        MockHttpServletResponse again = mvc.perform(write(post("/api/v1/spaces/" + space + "/webhooks/" + webhookId
                + "/deliveries/" + deliveryId + "/redeliver"), null).with(as(admin, "admin"))).andReturn().getResponse();
        assertThat(again.getStatus()).isEqualTo(202);
        JsonNode copy = JSON.readTree(again.getContentAsString());
        // La copia aún no se intentó; la original muestra la duración de su último intento.
        assertThat(copy.path("last_duration_ms").isNull()).isTrue();
        JsonNode listed = JSON.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/spaces/" + space + "/webhooks/" + webhookId + "/deliveries").with(as(admin, "admin")))
                .andReturn().getResponse().getContentAsString()).path("items");
        assertThat(listed.toString()).containsPattern("\"last_duration_ms\":[0-9]+");
        assertThat(copy.path("event_id").asString()).isEqualTo(done.get("event_id").toString());
        assertThat(copy.path("redelivery_of").asString()).isEqualTo(deliveryId);
    }

    @Test
    void redirectIsNotFollowedAndRebindingToPrivateAddressIsDeadAtOnce() throws Exception {
        create("https://hooks.example.com/redirige");
        create("https://cambia.example.com/hook");
        outbox.publish(space, "alert.opened", UUID.randomUUID(), "alert/x", Instant.now(),
                Map.of("alert_id", UUID.randomUUID().toString()));
        when(transport.post(any(), any(), any())).thenReturn(new WebhookTransport.Outcome(302, "redirect"));
        when(resolver.resolve("cambia.example.com")).thenReturn(new InetAddress[] {InetAddress.getByName("127.0.0.1")});
        assertThat(dispatcher.runOnce(Instant.now().plusSeconds(1))).isEqualTo(2);
        Map<String, String> byError = Map.copyOf(jdbc.sql("SELECT last_error, state FROM webhook_delivery WHERE space_id = ?")
                .param(space).query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
        assertThat(byError).containsEntry("redirect", "retrying").containsEntry("blocked_destination", "dead");
    }
}
