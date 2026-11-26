package pe.edu.pucp.tesis.spazia.space.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Almacén de fotos en disco para el desarrollo local y las pruebas ({@code spazia.photos.storage=local}, valor por defecto). La
 * nube usa el adaptador de S3 y CloudFront (ADR-0013), que reemplaza a este con otro valor de la propiedad. La firma de entrega es
 * un HMAC con una clave aleatoria del proceso.
 */
@Component
@ConditionalOnProperty(name = "spazia.photos.storage", havingValue = "local", matchIfMissing = true)
class LocalPhotoStorage implements PhotoStorage {

    private final Path root;
    private final byte[] secret = new byte[32];

    LocalPhotoStorage(@Value("${spazia.photos.local-dir:}") String dir) {
        try {
            this.root = dir.isBlank() ? Files.createTempDirectory("spazia-photos") : Files.createDirectories(Path.of(dir));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        new SecureRandom().nextBytes(secret);
    }

    private Path path(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Clave de objeto fuera del almacén");
        }
        return p;
    }

    @Override
    public Upload presignPut(String key, String contentType, long sizeBytes, Duration ttl) {
        Instant expires = Instant.now().plus(ttl);
        return new Upload("http://localhost:9000/local-photos/" + key + "?expires=" + expires.getEpochSecond(),
                Map.of("Content-Type", contentType, "Content-Length", Long.toString(sizeBytes)));
    }

    @Override
    public Optional<Long> size(String key) {
        try {
            return Files.exists(path(key)) ? Optional.of(Files.size(path(key))) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public byte[] read(String key) {
        try {
            return Files.readAllBytes(path(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void write(String key, byte[] data) {
        try {
            Files.createDirectories(path(key).getParent());
            Files.write(path(key), data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(path(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String signedUrl(String key, Instant expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            String sig = HexFormat.of().formatHex(mac.doFinal((key + "|" + expires.getEpochSecond()).getBytes()));
            return "http://localhost:9000/local-photos/" + key + "?expires=" + expires.getEpochSecond() + "&signature=" + sig;
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
