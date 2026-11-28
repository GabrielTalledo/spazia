package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.time.Clock;
import java.util.Arrays;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;

/**
 * Cableado del canal efímero (ADR-0024): {@code spazia.devices.snapshot.channel} elige «memory» o «mqtt»; sin valor rige mqtt si hay
 * punto de datos de IoT. El doble en memoria impide arrancar en producción.
 */
@Configuration
class InstantConfig {

    private static final String CHANNEL = "'${spazia.devices.snapshot.channel:}'";
    private static final String ENDPOINT = "'${spazia.devices.snapshot.endpoint:}'";

    @Bean
    @ConditionalOnExpression(CHANNEL + " == 'memory' or (" + CHANNEL + ".isBlank() and " + ENDPOINT + ".isBlank())")
    InMemorySnapshotChannel inMemorySnapshotChannel(Environment config) {
        String environment = config.getProperty("spazia.env", "local");
        requireNonProduction(environment, config.getActiveProfiles());
        return new InMemorySnapshotChannel(environment);
    }

    @Bean
    @ConditionalOnExpression(CHANNEL + " == 'mqtt' or (" + CHANNEL + ".isBlank() and !" + ENDPOINT + ".isBlank())")
    SnapshotChannel mqttSnapshotChannel(Environment config) {
        String endpoint = config.getProperty("spazia.devices.snapshot.endpoint", "");
        if (endpoint.isBlank()) {
            throw new IllegalStateException("El canal mqtt de la vista instantánea necesita spazia.devices.snapshot.endpoint");
        }
        return new MqttSnapshotChannel(config.getProperty("spazia.env", "local"), new IotWebSocketUrlSigner(endpoint,
                config.getProperty("spazia.iot.region", "us-east-1"), DefaultCredentialsProvider.builder().build(), Clock.systemUTC()));
    }

    static void requireNonProduction(String environment, String[] profiles) {
        if ("prod".equals(environment) || Arrays.asList(profiles).contains("prod")) {
            throw new IllegalStateException("El canal en memoria de la vista instantánea no se admite en producción");
        }
    }
}
