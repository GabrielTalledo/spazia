package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Consumidor real contra ElasticMQ (ADR-0004, SPEC-006 R11 y R14, INV-01): confirma, rechaza, no borra si la transacción falla
 * y abre el circuito sin gastar recibos cuando cae una dependencia.
 */
@SpringBootTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SqsIngestTest {

    private static final GenericContainer<?> SQS = new GenericContainer<>("softwaremill/elasticmq-native:1.7.1").withExposedPorts(9324);
    private static final String ENDPOINT;
    private static final String QUEUE_URL;
    private static final SqsClient CLIENT;

    static {
        SQS.start();
        ENDPOINT = "http://" + SQS.getHost() + ":" + SQS.getMappedPort(9324);
        CLIENT = SqsClient.builder().region(Region.US_EAST_1).endpointOverride(URI.create(ENDPOINT))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("t", "t"))).build();
        CLIENT.createQueue(CreateQueueRequest.builder().queueName("ingest-test").build());
        QUEUE_URL = ENDPOINT + "/000000000000/ingest-test";
    }

    private static final AtomicReference<RuntimeException> FAILURE = new AtomicReference<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spazia.ingest.queue-url", () -> QUEUE_URL);
        registry.add("spazia.ingest.sqs-endpoint", () -> ENDPOINT);
        registry.add("spazia.ingest.wait-time-seconds", () -> 1);
        registry.add("spazia.ingest.idle-pause-millis", () -> 100);
        registry.add("spazia.ingest.circuit.open-wait-seconds", () -> 1);
    }

    @MockitoSpyBean
    IngestPipeline pipeline;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    CircuitBreaker circuit;

    @AfterEach
    void clearFailure() {
        FAILURE.set(null);
    }

    private void failWhileSet() {
        doAnswer(invocation -> {
            RuntimeException failure = FAILURE.get();
            if (failure != null && String.valueOf((Object) invocation.getArgument(0)).contains("FAIL_MARK")) {
                throw failure;
            }
            return invocation.callRealMethod();
        }).when(pipeline).process(any(), any(), any());
    }

    private UUID assignedNode() {
        UUID node = UUID.randomUUID();
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version)
                VALUES (:id, :id::text, 'rpi5', false, true, 'active', '1.0.0', 1)
                """).param("id", node).update();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 20, '{}'::jsonb, '#112233', false, 'active')
                """).param("s", space).param("slug", space.toString().replace("-", "").substring(0, 10)).update();
        jdbc.sql("""
                INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid)
                VALUES (gen_random_uuid(), :n, :s, tstzrange(now() - interval '1 day', NULL))
                """).param("n", node).param("s", space).update();
        return node;
    }

    private static void send(UUID node, String extra) {
        String body = """
                {"node_id":"%s","kind":"event","received_at":%d,"v":1,"msg_id":"%s","sent_at":"%s","config_version":7,
                 "reason":"on_change","code":"sensor_fault","ts":"%s","detail":{}%s}
                """.formatted(node, System.currentTimeMillis(), IngestPipelineTest.uuid7(), IngestPipelineTest.now(),
                IngestPipelineTest.now(), extra);
        CLIENT.sendMessage(SendMessageRequest.builder().queueUrl(QUEUE_URL).messageBody(body).build());
    }

    private long events(UUID node) {
        return jdbc.sql("SELECT count(*) FROM node_event WHERE node_id = :n").param("n", node).query(Long.class).single();
    }

    private int pending() {
        var attributes = CLIENT.getQueueAttributes(r -> r.queueUrl(QUEUE_URL).attributeNames(
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE))
                .attributes();
        return Integer.parseInt(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES))
                + Integer.parseInt(attributes.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE));
    }

    @Test
    @Order(1)
    @DisplayName("R14: un mensaje inválido se borra con su motivo y el siguiente válido se procesa")
    void invalidMessageIsDeletedAndNextOneProcessed() {
        UUID node = assignedNode();
        CLIENT.sendMessage(SendMessageRequest.builder().queueUrl(QUEUE_URL).messageBody("{\"node_id\":\"x\"}").build());
        send(node, "");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(events(node)).isEqualTo(1);
            assertThat(pending()).isZero();
        });
    }

    @Test
    @Order(2)
    @DisplayName("R11: los parámetros por defecto del sondeo son 20 s, 10 mensajes y 60 s de visibilidad")
    void defaultPollingParameters() {
        var defaults = new IngestProperties("q", null, null, null, null, null, null, null);
        assertThat(defaults.waitTimeSeconds()).isEqualTo(20);
        assertThat(defaults.maxMessages()).isEqualTo(10);
        assertThat(defaults.visibilityTimeoutSeconds()).isEqualTo(60);
    }

    @Test
    @Order(3)
    @DisplayName("R14: con la base caída el circuito abre, no recibe y vuelve a cerrarse por sondeo, sin perder el mensaje")
    void circuitOpensAndRecovers() {
        failWhileSet();
        UUID node = assignedNode();
        FAILURE.set(new DataAccessResourceFailureException("base caída"));
        send(node, ",\"marker\":\"FAIL_MARK\"");
        await().atMost(Duration.ofSeconds(20)).until(() -> circuit.getState() != CircuitBreaker.State.CLOSED);
        FAILURE.set(null);
        await().atMost(Duration.ofSeconds(30)).until(() -> circuit.getState() == CircuitBreaker.State.CLOSED);
        assertThat(events(node)).isZero();
        assertThat(pending()).isEqualTo(1);
    }

    @Test
    @Order(4)
    @DisplayName("INV-01: si el procesamiento falla de forma inesperada el mensaje no se borra ni deja filas")
    void failedProcessingKeepsMessage() {
        failWhileSet();
        UUID node = assignedNode();
        int before = pending();
        FAILURE.set(new IllegalStateException("falla inesperada"));
        send(node, ",\"marker\":\"FAIL_MARK\"");
        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(pending()).isEqualTo(before + 1);
            assertThat(events(node)).isZero();
        });
    }
}
