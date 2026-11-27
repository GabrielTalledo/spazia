package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * Lee el depósito de respaldos con el rol de la instancia (RNF-12): lista el prefijo, toma el más reciente y consulta su estado de
 * réplica. Solo lectura; los volcados los escribe la orden programada de SSM (infra/tofu/environment/db_backup.tf).
 */
class S3BackupCatalog implements BackupCatalog, AutoCloseable {

    static final String FAILURE_MARKER = "status/last-failure.json";

    private final S3Client s3;
    private final String bucket;

    S3BackupCatalog(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Override
    public Optional<Listing> latest(String prefix) {
        List<S3Object> objects = s3.listObjectsV2Paginator(r -> r.bucket(bucket).prefix(prefix)).contents().stream()
                .filter(o -> o.key().endsWith(".dump")).toList();
        return objects.stream().max(Comparator.comparing(S3Object::lastModified)).map(last -> {
            String replication = s3.headObject(r -> r.bucket(bucket).key(last.key())).replicationStatusAsString();
            return new Listing(last.lastModified(), last.size(), objects.size(), replication);
        });
    }

    @Override
    public Optional<Instant> lastFailure() {
        try {
            return Optional.of(s3.headObject(r -> r.bucket(bucket).key(FAILURE_MARKER)).lastModified());
        } catch (S3Exception e) {
            // HEAD sin cuerpo: un objeto ausente llega como 404 genérico, no como NoSuchKey.
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public void close() {
        s3.close();
    }
}
