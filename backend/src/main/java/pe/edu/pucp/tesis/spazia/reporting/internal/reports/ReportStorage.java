package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.time.Duration;

/**
 * Depósito de los archivos de reporte (FE-73, D-22): S3 privado en la nube y memoria en desarrollo y pruebas. La descarga es siempre
 * una URL firmada de vida corta que emite la ruta autenticada; el depósito nunca es público.
 */
interface ReportStorage {

    void put(String key, byte[] data, String contentType);

    /** URL firmada de lectura válida durante {@code ttl}. */
    String presignGet(String key, Duration ttl);
}
