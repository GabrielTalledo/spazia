package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import pe.edu.pucp.tesis.spazia.assistant.adapter.HttpModelAdapter;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Elige el proveedor ({@code none}: modo sin IA; {@code http}; {@code scripted}: DPR-036, prohibido con el perfil prod) y su
 * política de reintentos y circuito (CAMBIO-008).
 */
@Configuration
class ModelConfig {

    private static final Logger LOG = LoggerFactory.getLogger(ModelConfig.class);

    static class Scripted implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return "scripted".equals(context.getEnvironment().getProperty("spazia.assistant.provider"));
        }
    }

    @Bean
    @Conditional(Scripted.class)
    ScriptedModelPort scriptedModelPort(Environment environment) {
        requireNonProduction(environment.getActiveProfiles());
        return new ScriptedModelPort();
    }

    static void requireNonProduction(String[] profiles) {
        var active = Arrays.asList(profiles);
        if (active.contains("prod") || !(active.contains("test") || active.contains("local"))) {
            throw new IllegalStateException("El proveedor guionado solo se admite en los perfiles de prueba y local (DPR-036)");
        }
    }

    @Bean
    ModelGateway modelGateway(ObjectProvider<ScriptedModelPort> scripted, Environment env, JsonMapper mapper, Clock clock,
            MeterRegistry meters, @Value("${spazia.assistant.timeout:20s}") Duration timeout,
            @Value("${spazia.assistant.circuit.failures:3}") int failures,
            @Value("${spazia.assistant.circuit.window:60s}") Duration window,
            @Value("${spazia.assistant.circuit.open-for:60s}") Duration openFor,
            @Value("${spazia.assistant.retry.max-attempts:3}") int attempts,
            @Value("${spazia.assistant.retry.max-retry-after:15s}") Duration maxRetryAfter,
            @Value("${spazia.assistant.retry.deadline:45s}") Duration deadline,
            @Value("${spazia.assistant.credential-cooldown:5m}") Duration credentialCooldown) {
        String provider = env.getProperty("spazia.assistant.provider", "none");
        ModelPort port = switch (provider) {
            case "none" -> null;
            case "scripted" -> scripted.getObject();
            case "http" -> http(env, mapper, timeout);
            default -> throw new IllegalStateException("spazia.assistant.provider no admitido: " + provider);
        };
        ModelGateway.Policy policy = new ModelGateway.Policy(attempts, ModelGateway.Policy.DEFAULT.baseDelay(),
                ModelGateway.Policy.DEFAULT.maxDelay(), maxRetryAfter, deadline, ModelGateway.Policy.DEFAULT.maxTokensCeiling());
        ModelGateway gateway = new ModelGateway(port, clock, failures, window, openFor, meters, policy, Math::random,
                d -> Thread.sleep(d.toMillis()));
        gateway.credentialCooldown(credentialCooldown);
        return gateway;
    }

    /** Sin parámetros o sin acceso, la plataforma arranca en modo sin IA (INV-09). */
    private static ModelPort http(Environment env, JsonMapper mapper, Duration timeout) {
        String prefix = env.getProperty("spazia.assistant.ssm-prefix", "/tesis-spazia/prod/llm");
        String region = env.getProperty("spazia.ingest.region", "us-east-1");
        try (SsmClient ssm = SsmClient.builder().region(Region.of(region)).build()) {
            return new HttpModelAdapter(new HttpModelAdapter.Settings(read(ssm, prefix + "/base-url"), read(ssm, prefix + "/model"),
                    read(ssm, prefix + "/api-version"), read(ssm, prefix + "/api-key"), timeout,
                    env.getProperty("spazia.assistant.model.thinking", "disabled"),
                    env.getProperty("spazia.assistant.model.effort", "")), mapper);
        } catch (RuntimeException e) {
            LOG.error("No se pudo configurar el proveedor del asistente ({}): modo sin IA", e.getClass().getSimpleName());
            return null;
        }
    }

    private static String read(SsmClient ssm, String name) {
        return ssm.getParameter(b -> b.name(name).withDecryption(true)).parameter().value();
    }
}
