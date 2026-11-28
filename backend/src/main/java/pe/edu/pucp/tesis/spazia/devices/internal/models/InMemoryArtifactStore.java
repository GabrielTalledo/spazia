package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Doble en memoria del almacén de artefactos para desarrollo y pruebas, sin nube (SPEC-023 §3). */
class InMemoryArtifactStore implements ArtifactStore {

    private final Map<String, Stored> objects = new ConcurrentHashMap<>();
    private final Clock clock;

    InMemoryArtifactStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Upload presignPut(String key, long sizeBytes, String sha256Hex, Duration ttl) {
        String checksum = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256Hex));
        return new Upload(objectUrl(key), Map.of("x-amz-checksum-sha256", checksum, "content-length", Long.toString(sizeBytes)),
                clock.instant().plus(ttl));
    }

    @Override
    public Optional<Stored> head(String key) {
        return Optional.ofNullable(objects.get(key));
    }

    @Override
    public String objectUrl(String key) {
        return "https://artifacts.invalid/" + key;
    }

    void put(String key, long sizeBytes, String sha256Hex) {
        objects.put(key, new Stored(sizeBytes, sha256Hex));
    }
}
