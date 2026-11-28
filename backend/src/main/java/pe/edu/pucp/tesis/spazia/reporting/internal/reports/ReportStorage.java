package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.time.Duration;

/**
 * Depósito de los archivos de reporte (FE-73, D-22): S3 privado en la nube y memoria en desarrollo y pruebas. La descarga es siempre
 * una URL firmada de vida corta que emite la ruta autenticada; el depósito nunca es público.
 */
public interface ReportStorage {

    void put(String key, byte[] data, String contentType);

    /** URL firmada de lectura válida durante {@code ttl}. */
    String presignGet(String key, Duration ttl);

    /**
     * URL firmada que obliga la descarga con nombre legible y tipo según el formato (SR-12, R13): {@code response-content-disposition}
     * y {@code response-content-type} van firmados, así la persona no puede cambiarlos. Sin soporte, cae a la firma simple.
     */
    default String presignGet(String key, Duration ttl, String contentDisposition, String contentType) {
        return presignGet(key, ttl);
    }
}
