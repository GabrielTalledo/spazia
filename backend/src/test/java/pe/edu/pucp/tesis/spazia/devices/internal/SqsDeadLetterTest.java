package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.net.URI;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** SPEC-006 R11/R14: un fallo permanente del mensaje (PL/pgSQL, SQLState P0001) agota 5 recibos y llega a la cola de fallidos. */
@SpringBootTest
class SqsDeadLetterTest {

    private static final GenericContainer<?> SQS = new GenericContainer<>("softwaremill/elasticmq-native:1.7.1").withExposedPorts(9324);
    private static final String ENDPOINT;
    private static final String QUEUE_URL;
    private static final String DLQ_URL;
    private static final SqsClient CLIENT;

    static {
        SQS.start();
        ENDPOINT = "http://" + SQS.getHost() + ":" + SQS.getMappedPort(9324);
        CLIENT = SqsClient.builder().region(Region.US_EAST_1).endpointOverride(URI.create(ENDPOINT))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("t", "t"))).build();
        CLIENT.createQueue(CreateQueueRequest.builder().queueName("dlq-test-dead").build());
        DLQ_URL = ENDPOINT + "/000000000000/dlq-test-dead";
        String arn = CLIENT.getQueueAttributes(GetQueueAttributesRequest.builder().queueUrl(DLQ_URL)
                .attributeNames(QueueAttributeName.QUEUE_ARN).build()).attributes().get(QueueAttributeName.QUEUE_ARN);
        CLIENT.createQueue(CreateQueueRequest.builder().queueName("dlq-test").attributes(java.util.Map.of(
                QueueAttributeName.REDRIVE_POLICY, "{\"deadLetterTargetArn\":\"" + arn + "\",\"maxReceiveCount\":\"5\"}")).build());
        QUEUE_URL = ENDPOINT + "/000000000000/dlq-test";
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spazia.ingest.queue-url", () -> QUEUE_URL);
        registry.add("spazia.ingest.sqs-endpoint", () -> ENDPOINT);
        registry.add("spazia.ingest.wait-time-seconds", () -> 1);
        registry.add("spazia.ingest.idle-pause-millis", () -> 100);
        registry.add("spazia.ingest.visibility-timeout-seconds", () -> 1);
    }

    @MockitoSpyBean
    IngestPipeline pipeline;

    @Autowired
    CircuitBreaker circuit;

    @Test
    @DisplayName("R11/R14: una excepción genérica de PL/pgSQL no abre el circuito y el mensaje llega a fallidos tras 5 recibos")
    void permanentPlpgsqlFailureEndsInDeadLetterQueue() {
        doAnswer(invocation -> {
            throw new UncategorizedSQLException("insert", "INSERT", new SQLException("fallo de prueba", "P0001"));
        }).when(pipeline).process(any(), any(), any());
        CLIENT.sendMessage(SendMessageRequest.builder().queueUrl(QUEUE_URL).messageBody("{\"x\":1}").build());

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(
                CLIENT.receiveMessage(ReceiveMessageRequest.builder().queueUrl(DLQ_URL).waitTimeSeconds(1).build()).messages())
                .hasSize(1));
        assertThat(circuit.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
