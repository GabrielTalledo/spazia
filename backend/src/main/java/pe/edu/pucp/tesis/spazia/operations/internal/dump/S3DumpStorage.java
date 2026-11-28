package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import java.net.URI;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

/**
 * Sube el respaldo al depósito {@code spazia.operations.dump.bucket} con cifrado del lado del servidor. Con
 * {@code spazia.operations.dump.endpoint} (MinIO local) usa direccionamiento por ruta y credenciales locales; en la nube rige la cadena
 * por defecto (rol de la instancia, RNF-12).
 */
@Component
@ConditionalOnExpression("!'${spazia.operations.dump.bucket:}'.isBlank()")
class S3DumpStorage implements DumpStorage, AutoCloseable {

    private final S3Client s3;
    private final String bucket;

    S3DumpStorage(@Value("${spazia.operations.dump.bucket}") String bucket,
                  @Value("${spazia.operations.dump.endpoint:}") String endpoint,
                  @Value("${spazia.backup.region:us-east-1}") String region) {
        this.bucket = bucket;
        var builder = S3Client.builder().region(Region.of(region));
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true)
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                            System.getenv().getOrDefault("SPAZIA_DUMP_ACCESS_KEY", "local"),
                            System.getenv().getOrDefault("SPAZIA_DUMP_SECRET_KEY", "local"))));
        }
        this.s3 = builder.build();
    }

    @Override
    public void put(String key, Path file) {
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key).serverSideEncryption(ServerSideEncryption.AES256).build(),
                RequestBody.fromFile(file));
    }

    @Override
    public void close() {
        s3.close();
    }
}
