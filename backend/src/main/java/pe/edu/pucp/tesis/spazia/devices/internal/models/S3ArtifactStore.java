package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Artefactos en el depósito privado (prefijo {@code models/}); S3 rechaza la subida cuyo contenido no coincide con el SHA-256 firmado. */
class S3ArtifactStore implements ArtifactStore {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    S3ArtifactStore(S3Client s3, S3Presigner presigner, String bucket) {
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket;
    }

    @Override
    public Upload presignPut(String key, long sizeBytes, String sha256Hex, Duration ttl) {
        String checksum = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256Hex));
        PutObjectRequest put = PutObjectRequest.builder().bucket(bucket).key(key).contentLength(sizeBytes).checksumSHA256(checksum).build();
        var signed = presigner.presignPutObject(r -> r.signatureDuration(ttl).putObjectRequest(put));
        return new Upload(signed.url().toString(),
                Map.of("x-amz-checksum-sha256", checksum, "content-length", Long.toString(sizeBytes)), signed.expiration());
    }

    @Override
    public Optional<Stored> head(String key) {
        try {
            HeadObjectResponse head = s3.headObject(r -> r.bucket(bucket).key(key).checksumMode(ChecksumMode.ENABLED));
            String checksum = head.checksumSHA256();
            // Sin huella registrada en S3 no hay forma de verificar: se informa como no coincidente.
            String hex = checksum == null ? "" : HexFormat.of().formatHex(Base64.getDecoder().decode(checksum));
            return Optional.of(new Stored(head.contentLength(), hex));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    @Override
    public String objectUrl(String key) {
        return "https://" + bucket + ".s3.amazonaws.com/" + key;
    }
}
