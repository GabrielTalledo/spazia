package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Puerto del almacén de artefactos (SPEC-023 R1, R2): URL prefirmada de subida con SHA-256 obligatorio y lectura de lo subido. */
interface ArtifactStore {

    record Upload(String url, Map<String, String> headers, Instant expiresAt) {
    }

    record Stored(long sizeBytes, String sha256Hex) {
    }

    Upload presignPut(String key, long sizeBytes, String sha256Hex, Duration ttl);

    /** Tamaño y huella del objeto subido; vacío si no existe. */
    Optional<Stored> head(String key);

    /** URL del objeto que el documento del trabajo marca para que <i>Jobs</i> la prefirme al pedirla el nodo (D-07). */
    String objectUrl(String key);
}
