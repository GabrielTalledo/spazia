package pe.edu.pucp.tesis.spazia.reporting.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Datos abiertos (SPEC-030, FE-58): conjuntos agregados y anonimizados por espacio que publica la API pública y la fachada
 * SensorThings (ADR-0026). Solo cifras agregadas; nunca personas ni identificadores internos de nodos.
 */
public interface OpenData {

    /** Conjuntos publicados. */
    List<Dataset> listPublished();

    /** Espacios incluidos en un conjunto publicado; vacío si no existe o no está publicado. */
    List<UUID> spacesOf(String datasetSlug);

    /** Conjunto publicado con su licencia y su periodo de cobertura. */
    record Dataset(String slug, String title, String license, LocalDate coverageFrom, LocalDate coverageTo) {
    }
}
