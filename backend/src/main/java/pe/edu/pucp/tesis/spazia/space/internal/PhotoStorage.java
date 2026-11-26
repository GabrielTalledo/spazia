package pe.edu.pucp.tesis.spazia.space.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Puerta al almacén privado de fotos (D-22, ADR-0013): URL prefirmada de subida de vida corta hacia {@code incoming/}, lectura y
 * borrado de objetos y URL firmadas de entrega por la CDN. Nada de imágenes de cámara pasa por aquí (INV-07).
 */
interface PhotoStorage {

    /** URL de un PUT único y las cabeceras firmadas que el navegador debe enviar tal cual. */
    record Upload(String url, Map<String, String> headers) {
    }

    Upload presignPut(String key, String contentType, long sizeBytes, Duration ttl);

    /** Tamaño del objeto en bytes; vacío si no existe. */
    Optional<Long> size(String key);

    byte[] read(String key);

    void write(String key, byte[] data);

    void delete(String key);

    /** URL de entrega firmada que vence en {@code expires}. */
    String signedUrl(String key, Instant expires);
}
