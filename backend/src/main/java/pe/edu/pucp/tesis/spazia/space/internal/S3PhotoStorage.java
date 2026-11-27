package pe.edu.pucp.tesis.spazia.space.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

/**
 * Almacén de fotos en el depósito privado de S3 (D-22, ADR-0013; {@code spazia.photos.storage=s3}). Las subidas prefirmadas solo van a
 * {@code incoming/} (caducan por ciclo de vida) y las variantes sin EXIF solo a {@code media/}, el único prefijo que lee la CDN. Las
 * credenciales son las del rol de la instancia (RNF-12); la instancia no guarda bytes (INV-13).
 */
class S3PhotoStorage implements PhotoStorage {

    static final String INCOMING_PREFIX = "incoming/";

    private static final String IMMUTABLE = "public, max-age=31536000, immutable";

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;
    private final CloudFrontPhotoSigner signer;

    S3PhotoStorage(S3Client s3, S3Presigner presigner, String bucket, CloudFrontPhotoSigner signer) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("Falta el nombre del depósito de fotos.");
        }
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket;
        this.signer = signer;
    }

    @Override
    public Upload presignPut(String key, String contentType, long sizeBytes, Duration ttl) {
        requirePrefix(key, INCOMING_PREFIX);
        PutObjectRequest put = PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).contentLength(sizeBytes)
                .build();
        PresignedPutObjectRequest p = presigner.presignPutObject(b -> b.signatureDuration(ttl).putObjectRequest(put));
        Map<String, String> headers = new LinkedHashMap<>();
        p.signedHeaders().forEach((name, values) -> {
            if (!"host".equalsIgnoreCase(name)) {
                headers.put(name, String.join(",", values));
            }
        });
        return new Upload(p.url().toString(), headers);
    }

    @Override
    public Optional<Long> size(String key) {
        try {
            return Optional.of(s3.headObject(b -> b.bucket(bucket).key(key)).contentLength());
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public byte[] read(String key) {
        return s3.getObjectAsBytes(b -> b.bucket(bucket).key(key)).asByteArray();
    }

    @Override
    public void write(String key, byte[] data) {
        requirePrefix(key, CloudFrontPhotoSigner.MEDIA_PREFIX);
        s3.putObject(b -> b.bucket(bucket).key(key).contentType("image/jpeg").cacheControl(IMMUTABLE), RequestBody.fromBytes(data));
    }

    @Override
    public void delete(String key) {
        if (key != null) {
            s3.deleteObject(b -> b.bucket(bucket).key(key));
        }
    }

    @Override
    public String signedUrl(String key, Instant expires) {
        return signer.sign(key, expires);
    }

    private static void requirePrefix(String key, String prefix) {
        if (key == null || !key.startsWith(prefix) || key.contains("..")) {
            throw new IllegalArgumentException("Clave de objeto fuera del prefijo " + prefix);
        }
    }
}
