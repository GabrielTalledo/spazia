package pe.edu.pucp.tesis.spazia.space.internal;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.ssm.SsmClient;

/**
 * Cableado del almacén de fotos en la nube (D-22, ADR-0013), activo solo con {@code spazia.photos.storage=s3}. Rige la cadena de
 * credenciales por defecto (rol de la instancia, RNF-12); la clave privada de firma se lee una vez de Parameter Store (SecureString) y
 * solo vive en memoria. Falta de configuración o clave inválida impiden el arranque en lugar de servir fotos sin firma.
 */
@Configuration
@EnableConfigurationProperties(PhotoProperties.class)
@ConditionalOnProperty(name = "spazia.photos.storage", havingValue = "s3")
class S3PhotoConfig {

    @Bean(destroyMethod = "close")
    S3Client photoS3Client(PhotoProperties props) {
        return S3Client.builder().region(Region.of(props.region())).build();
    }

    @Bean(destroyMethod = "close")
    S3Presigner photoS3Presigner(PhotoProperties props) {
        return S3Presigner.builder().region(Region.of(props.region())).build();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    SsmClient photoSsmClient(PhotoProperties props) {
        return SsmClient.builder().region(Region.of(props.region())).build();
    }

    @Bean
    CloudFrontPhotoSigner cloudFrontPhotoSigner(PhotoProperties props, SsmClient ssm) {
        String name = props.privateKeyParameter();
        if (name == null || name.isBlank() || !name.startsWith("/")) {
            throw new IllegalStateException("Falta el nombre del parámetro con la clave de firma de fotos.");
        }
        String pem = ssm.getParameter(r -> r.name(name).withDecryption(true)).parameter().value();
        return new CloudFrontPhotoSigner(props.baseUrl(), props.keyPairId(), CloudFrontPhotoSigner.parsePrivateKey(pem));
    }

    @Bean
    S3PhotoStorage s3PhotoStorage(S3Client photoS3Client, S3Presigner photoS3Presigner, PhotoProperties props,
            CloudFrontPhotoSigner signer) {
        return new S3PhotoStorage(photoS3Client, photoS3Presigner, props.bucket(), signer);
    }
}
