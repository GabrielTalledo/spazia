package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.iot.IotClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.ssm.SsmClient;

/** Cableado de modelos firmados (SPEC-023): S3, Jobs y la clave pública en la nube; dobles en memoria sin configuración. */
@Configuration
@EnableConfigurationProperties(ModelProperties.class)
class ModelsConfig {

    @Bean
    ArtifactStore artifactStore(ModelProperties props, Clock clock) {
        if (props.bucket().isBlank()) {
            return new InMemoryArtifactStore(clock);
        }
        Region region = Region.of(props.region());
        return new S3ArtifactStore(S3Client.builder().region(region).build(), S3Presigner.builder().region(region).build(),
                props.bucket());
    }

    @Bean
    JobsGateway jobsGateway(ModelProperties props, ObjectProvider<IotClient> iot) {
        IotClient client = iot.getIfAvailable();
        return client == null ? new InMemoryJobsGateway() : new AwsJobsGateway(client, props.region(), props.jobs());
    }

    @Bean
    ManifestVerifier manifestVerifier(ModelProperties props) {
        // En la nube la clave pública llega de Parameter Store; en local y en pruebas, de la configuración.
        Supplier<String> key = () -> props.signingPublicKey().isBlank() && !props.bucket().isBlank()
                ? read(props.region(), props.signingPublicKeyParameter()) : props.signingPublicKey();
        return new ManifestVerifier(key);
    }

    private static String read(String region, String parameter) {
        try (SsmClient ssm = SsmClient.builder().region(Region.of(region)).build()) {
            return ssm.getParameter(r -> r.name(parameter)).parameter().value();
        }
    }
}
