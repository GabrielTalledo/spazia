package pe.edu.pucp.tesis.spazia.devices.internal;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Cableado del consumidor de la cola de ingesta (ADR-0004): cliente SQS, circuito y bucle. Solo se activa si hay URL de cola
 * ({@code SPAZIA_INGEST_QUEUE_URL}); el punto de conexión propio ({@code SPAZIA_INGEST_SQS_ENDPOINT}) es solo del emulador local.
 */
@Configuration
@EnableConfigurationProperties(IngestProperties.class)
class IngestConfig {

    @Bean
    @ConditionalOnMissingBean(MeterRegistry.class)
    MeterRegistry ingestMeterRegistry() {
        return new SimpleMeterRegistry();
    }

    @Configuration
    @ConditionalOnExpression("!'${spazia.ingest.queue-url:}'.isBlank()")
    static class Consumer {

        @Bean(destroyMethod = "close")
        SqsClient ingestSqsClient(IngestProperties props) {
            var builder = SqsClient.builder().region(Region.of(props.region()));
            if (props.sqsEndpoint() != null && !props.sqsEndpoint().isBlank()) {
                // Emulador local: credenciales ficticias; en la nube rige la cadena por defecto (rol de la instancia).
                builder.endpointOverride(URI.create(props.sqsEndpoint()))
                        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")));
            }
            return builder.build();
        }

        @Bean
        CircuitBreaker ingestCircuit(IngestProperties props, MeterRegistry registry) {
            IngestProperties.Circuit c = props.circuit();
            CircuitBreaker breaker = CircuitBreaker.of("ingest", CircuitBreakerConfig.custom()
                    .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                    .slidingWindowSize(c.slidingWindowSize())
                    .minimumNumberOfCalls(c.minimumCalls())
                    .failureRateThreshold(c.failureRatePercent())
                    .waitDurationInOpenState(Duration.ofSeconds(c.openWaitSeconds()))
                    .permittedNumberOfCallsInHalfOpenState(1)
                    .build());
            // 0 = cerrado, 1 = abierto, 2 = semiabierto (SPEC-006 §2: estado del circuito).
            Gauge.builder("ingest_circuit_state", breaker, b -> switch (b.getState()) {
                case OPEN, FORCED_OPEN -> 1;
                case HALF_OPEN -> 2;
                default -> 0;
            }).register(registry);
            return breaker;
        }

        @Bean
        SqsNodeMessageSource nodeMessageSource(SqsClient sqs, IngestProperties props, MessageProcessor processor,
                                               CircuitBreaker ingestCircuit, JdbcClient jdbc, IngestMetrics metrics) {
            return new SqsNodeMessageSource(sqs, props, processor, ingestCircuit, jdbc, metrics);
        }
    }
}
