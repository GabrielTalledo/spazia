package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Cableado del estado del respaldo (FE-97, ADR-0017). Con depósito configurado lee S3 con un cliente propio; sin él (desarrollo local)
 * rige el catálogo vacío y la vista muestra «sin respaldo» en lugar de inventar un estado.
 */
@Configuration
@EnableConfigurationProperties(BackupProperties.class)
class BackupConfig {

    @Bean
    BackupCatalog backupCatalog(BackupProperties props) {
        if (!props.configured()) {
            return BackupCatalog.none();
        }
        S3Client s3 = S3Client.builder().region(Region.of(props.region() == null || props.region().isBlank() ? "us-east-1" : props.region()))
                .build();
        return new S3BackupCatalog(s3, props.bucket());
    }
}
