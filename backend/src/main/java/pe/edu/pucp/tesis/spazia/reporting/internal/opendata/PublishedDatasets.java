package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.reporting.api.OpenData;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Puerto {@code reporting.api.OpenData} (FE-90, ADR-0029, DPR-089): catálogo, fichas y filas de lo publicado, sin borradores. Las
 * filas salen de {@link OpenDatasetRows} ya suprimidas, de modo que ningún consumidor puede saltarse la supresión.
 */
@Component
class PublishedDatasets implements OpenData {

    static final String LICENSE = "CC-BY-4.0";

    private final OpenDatasetStore store;
    private final OpenDatasetRows rows;

    PublishedDatasets(OpenDatasetStore store, OpenDatasetRows rows) {
        this.store = store;
        this.rows = rows;
    }

    @Override
    public List<Dataset> listPublished() {
        return store.published().stream()
                .map(d -> new Dataset(d.slug(), d.title(), LICENSE, d.from(), d.to())).toList();
    }

    @Override
    public List<UUID> spacesOf(String datasetSlug) {
        return store.findPublished(datasetSlug).map(OpenDatasetStore.Dataset::spaceIds).orElse(List.of());
    }

    @Override
    public List<DatasetCard> publishedCards() {
        return store.publishedCards(null).stream().map(PublishedDatasets::card).toList();
    }

    @Override
    public Optional<DatasetCard> card(String datasetSlug) {
        return store.publishedCards(datasetSlug).stream().findFirst().map(PublishedDatasets::card);
    }

    @Override
    public Optional<RowPage> rows(String datasetSlug, LocalDate from, LocalDate to, String cursor, int limit) {
        Cursor after = cursor == null ? null : Cursor.decode(cursor);
        return rows.page(datasetSlug, from, to, after, limit).map(r -> new RowPage(
                r.items().stream().map(x -> new Row(x.periodStart(), x.space(), x.variable(), x.value(), x.min(), x.max(), x.n(),
                        x.suppressed())).toList(),
                r.next() == null ? null : r.next().encode()));
    }

    /** El distrito no se registra en {@code space}: sale nulo, como admite el contrato. */
    private static DatasetCard card(OpenDatasetStore.Published p) {
        OpenDatasetStore.Dataset d = p.dataset();
        List<String> variables = "occupancy".equals(d.kind()) ? List.of() : d.variables();
        return new DatasetCard(d.slug(), d.title(), d.description(), d.kind(), d.granularity(), variables,
                p.spaceNames().stream().map(name -> new SpaceRef(name, null)).toList(), LICENSE, d.kMin(), d.from(), d.to(),
                p.updatedAt());
    }
}
