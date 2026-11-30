package pe.edu.pucp.tesis.spazia.devices.internal;

import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;
import software.amazon.awssdk.services.iot.IotClient;
import software.amazon.awssdk.services.iot.IotClientBuilder;
import software.amazon.awssdk.services.iotdataplane.IotDataPlaneClient;
import software.amazon.awssdk.services.iotdataplane.IotDataPlaneClientBuilder;
import software.amazon.awssdk.services.lambda.LambdaClient;

/**
 * Cableado del adaptador de AWS IoT (decisión 1 del lote): solo se activa con {@code SPAZIA_IOT_DATA_ENDPOINT}. En la nube rige la
 * cadena de credenciales por defecto (rol de la instancia, RNF-12); un punto de conexión de la propia máquina usa credenciales ficticias.
 */
@Configuration
@EnableConfigurationProperties(IotProperties.class)
@ConditionalOnExpression("!'${spazia.iot.data-endpoint:}'.isBlank()")
class IotConfig {

    @Bean(destroyMethod = "close")
    IotDataPlaneClient iotDataPlaneClient(IotProperties props) {
        IotDataPlaneClientBuilder builder = IotDataPlaneClient.builder().region(Region.of(props.region()))
                .endpointOverride(uri(props.dataEndpoint()));
        if (local(props.dataEndpoint())) {
            builder.credentialsProvider(fake());
        }
        return builder.build();
    }

    @Bean(destroyMethod = "close")
    IotClient iotClient(IotProperties props) {
        String endpoint = props.controlEndpoint() == null || props.controlEndpoint().isBlank() ? props.dataEndpoint()
                : props.controlEndpoint();
        IotClientBuilder builder = IotClient.builder().region(Region.of(props.region())).endpointOverride(uri(endpoint));
        if (local(endpoint)) {
            builder.credentialsProvider(fake());
        }
        return builder.build();
    }

    /** Cliente de Lambda solo para invocar al aprovisionador de nodos (ADR-0014); el rol del núcleo no tiene otro permiso de Lambda. */
    @Bean(destroyMethod = "close")
    LambdaClient lambdaClient(IotProperties props) {
        return LambdaClient.builder().region(Region.of(props.region())).build();
    }

    /** Métrica de la alarma de cuarentena (CP-39); con un punto de conexión local no hay CloudWatch al que publicar. */
    @Bean
    QuarantineMetric quarantineMetric(JdbcClient jdbc, IotProperties props) {
        return new QuarantineMetric(jdbc, local(props.dataEndpoint()) ? null
                : CloudWatchClient.builder().region(Region.of(props.region())).build());
    }

    @Bean
    AwsDeviceGateway awsDeviceGateway(IotDataPlaneClient data, IotClient control, IotProperties props) {
        return new AwsDeviceGateway(data, control, props.environment());
    }

    private static URI uri(String endpoint) {
        return URI.create(endpoint.contains("://") ? endpoint : "https://" + endpoint);
    }

    private static boolean local(String endpoint) {
        String host = uri(endpoint).getHost();
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
    }

    private static StaticCredentialsProvider fake() {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local"));
    }
}
