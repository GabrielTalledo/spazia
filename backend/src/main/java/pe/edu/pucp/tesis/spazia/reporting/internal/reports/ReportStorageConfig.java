package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Elige el depósito de reportes (FE-73, ADR-0015): con {@code spazia.reports.bucket} usa S3 con las credenciales del rol de la
 * instancia (RNF-12); sin él, memoria. Los clientes de S3 no se exponen como beans para no chocar con los del almacén de fotos.
 */
@Configuration
class ReportStorageConfig {

    @Bean
    ReportStorage reportStorage(@Value("${spazia.reports.bucket:}") String bucket,
                                @Value("${spazia.reports.region:us-east-1}") String region) {
        return bucket == null || bucket.isBlank() ? new Memory() : new S3(bucket, Region.of(region));
    }

    /** Doble en memoria: guarda los bytes y devuelve una URL {@code memory://} que no sale del proceso. */
    static final class Memory implements ReportStorage {

        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

        @Override
        public void put(String key, byte[] data, String contentType) {
            objects.put(key, data.clone());
        }

        @Override
        public String presignGet(String key, Duration ttl) {
            if (!objects.containsKey(key)) {
                throw new IllegalStateException("El archivo del reporte no está en el depósito.");
            }
            return "memory://reports/" + key;
        }

        @Override
        public String presignGet(String key, Duration ttl, String contentDisposition, String contentType) {
            return presignGet(key, ttl) + "?response-content-disposition="
                    + java.net.URLEncoder.encode(contentDisposition, java.nio.charset.StandardCharsets.UTF_8)
                    + "&response-content-type=" + java.net.URLEncoder.encode(contentType, java.nio.charset.StandardCharsets.UTF_8);
        }

        byte[] get(String key) {
            return objects.get(key);
        }
    }

    /** Depósito privado de S3 con descarga prefirmada (GET) de vida corta. */
    static final class S3 implements ReportStorage, AutoCloseable {

        private final String bucket;
        private final S3Client s3;
        private final S3Presigner presigner;

        S3(String bucket, Region region) {
            this.bucket = bucket;
            this.s3 = S3Client.builder().region(region).build();
            this.presigner = S3Presigner.builder().region(region).build();
        }

        @Override
        public void put(String key, byte[] data, String contentType) {
            s3.putObject(b -> b.bucket(bucket).key(key).contentType(contentType).serverSideEncryption("AES256"),
                    RequestBody.fromBytes(data));
        }

        @Override
        public String presignGet(String key, Duration ttl) {
            return presigner.presignGetObject(b -> b.signatureDuration(ttl).getObjectRequest(g -> g.bucket(bucket).key(key)))
                    .url().toString();
        }

        @Override
        public String presignGet(String key, Duration ttl, String contentDisposition, String contentType) {
            return presigner.presignGetObject(b -> b.signatureDuration(ttl).getObjectRequest(
                    g -> g.bucket(bucket).key(key).responseContentDisposition(contentDisposition).responseContentType(contentType)))
                    .url().toString();
        }

        @Override
        public void close() {
            s3.close();
            presigner.close();
        }
    }
}
