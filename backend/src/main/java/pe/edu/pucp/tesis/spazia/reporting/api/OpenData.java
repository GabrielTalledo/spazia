package pe.edu.pucp.tesis.spazia.reporting.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Datos abiertos (SPEC-030, FE-58, FE-90): conjuntos agregados y anonimizados por espacio que publica la API pública y la fachada
 * SensorThings (ADR-0026, ADR-0029). Solo cifras agregadas y ya suprimidas; nunca personas ni identificadores internos.
 */
public interface OpenData {

    /** Conjuntos publicados. */
    List<Dataset> listPublished();

    /** Espacios incluidos en un conjunto publicado; vacío si no existe o no está publicado. */
    List<UUID> spacesOf(String datasetSlug);

    /** Fichas de los conjuntos publicados, del más reciente al más antiguo (DPR-089). */
    List<DatasetCard> publishedCards();

    /** Ficha de un conjunto publicado; vacío si no existe, está en borrador o fue retirado. */
    Optional<DatasetCard> card(String datasetSlug);

    /**
     * Página de filas ya suprimidas (SPEC-030 R18); vacío si el conjunto no está publicado. Lanza {@link IllegalArgumentException}
     * si el rango supera 366 días, está invertido o el cursor no es válido.
     */
    Optional<RowPage> rows(String datasetSlug, LocalDate from, LocalDate to, String cursor, int limit);

    /** Conjunto publicado con su licencia y su periodo de cobertura. */
    record Dataset(String slug, String title, String license, LocalDate coverageFrom, LocalDate coverageTo) {
    }

    /** Ficha pública: solo nombres de espacios, variables, umbral k y periodo. */
    record DatasetCard(String slug, String title, String description, String kind, String granularity, List<String> variables,
                       List<SpaceRef> spaces, String license, int kMin, LocalDate from, LocalDate to, Instant updatedAt) {
    }

    /** Espacio por su nombre público; {@code district} nulo si no se conoce. */
    record SpaceRef(String name, String district) {
    }

    /** Celda agregada; {@code value}, {@code min}, {@code max} y {@code n} nulos si está suprimida. */
    record Row(Instant periodStart, String space, String variable, Double value, Double min, Double max, Integer n,
               boolean suppressed) {
    }

    /** {@code nextCursor} nulo cuando no quedan filas. */
    record RowPage(List<Row> items, String nextCursor) {
    }
}
