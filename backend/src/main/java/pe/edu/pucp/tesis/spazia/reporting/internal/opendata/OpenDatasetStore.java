package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Persistencia de {@code open_dataset} y sus espacios (FE-90, ADR-0029): definiciones; las filas nunca se copian. */
@Component
class OpenDatasetStore {

    record Dataset(UUID id, String slug, String title, String description, String kind, String granularity,
                   List<String> variables, List<UUID> spaceIds, int kMin, LocalDate from, LocalDate to, String status,
                   Instant publishedAt) {
    }

    private static final String SELECT = """
            SELECT d.*, ARRAY(SELECT s.space_id FROM open_dataset_space s WHERE s.dataset_id = d.dataset_id
                              ORDER BY s.space_id) AS space_ids
            FROM open_dataset d
            """;

    /** Conjunto publicado con su última modificación y los nombres de los espacios que hoy exponen datos públicos. */
    record Published(Dataset dataset, Instant updatedAt, List<String> spaceNames) {
    }

    private static final String PUBLISHED = """
            SELECT d.*, ARRAY(SELECT s.space_id FROM open_dataset_space s WHERE s.dataset_id = d.dataset_id
                              ORDER BY s.space_id) AS space_ids,
                   ARRAY(SELECT sp.name FROM open_dataset_space s
                           JOIN space sp ON sp.space_id = s.space_id AND sp.public_data_enabled AND sp.status <> 'archived'
                          WHERE s.dataset_id = d.dataset_id ORDER BY sp.name) AS space_names
            FROM open_dataset d
            WHERE d.status = 'published' AND (CAST(:slug AS text) IS NULL OR d.slug = CAST(:slug AS text))
            ORDER BY d.published_at DESC, d.slug LIMIT 200
            """;

    private final JdbcClient jdbc;

    OpenDatasetStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Dataset> list() {
        return jdbc.sql(SELECT + " ORDER BY d.created_at DESC, d.slug LIMIT 200").query((rs, i) -> map(rs)).list();
    }

    List<Dataset> published() {
        return jdbc.sql(SELECT + " WHERE d.status = 'published' ORDER BY d.published_at DESC LIMIT 200")
                .query((rs, i) -> map(rs)).list();
    }

    Optional<Dataset> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.dataset_id = ?").param(id).query((rs, i) -> map(rs)).optional();
    }

    Optional<Dataset> findPublished(String slug) {
        return jdbc.sql(SELECT + " WHERE d.slug = ? AND d.status = 'published'").param(slug).query((rs, i) -> map(rs))
                .optional();
    }

    /** Fichas publicadas; {@code slug} nulo = todas. */
    List<Published> publishedCards(String slug) {
        return jdbc.sql(PUBLISHED).param("slug", slug).query((rs, i) -> new Published(map(rs),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                array(rs.getArray("space_names")).stream().map(String.class::cast).toList())).list();
    }

    /** Serializa las escrituras para que dos publicaciones simultáneas no mezclen granularidades; dentro de una transacción. */
    void lock() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('reporting.open_dataset', 0))").query().listOfRows();
    }

    boolean slugTaken(String slug) {
        return jdbc.sql("SELECT count(*) FROM open_dataset WHERE slug = ?").param(slug).query(Long.class).single() > 0;
    }

    boolean publicSpace(UUID spaceId) {
        return jdbc.sql("SELECT count(*) FROM space WHERE space_id = ? AND public_data_enabled AND status <> 'archived'")
                .param(spaceId).query(Long.class).single() > 0;
    }

    boolean knownVariable(String code) {
        return jdbc.sql("SELECT count(*) FROM variable_catalog WHERE code = ?").param(code).query(Long.class).single() > 0;
    }

    /** Otro conjunto publicado del mismo tipo sobre alguno de los espacios y con otra granularidad (ADR-0029). */
    boolean publishedWithOtherGranularity(Dataset candidate) {
        for (UUID space : candidate.spaceIds()) {
            Long n = jdbc.sql("""
                            SELECT count(*) FROM open_dataset d JOIN open_dataset_space s ON s.dataset_id = d.dataset_id
                            WHERE d.status = 'published' AND d.dataset_id <> ? AND d.kind = ? AND d.granularity <> ?
                              AND s.space_id = ?
                            """)
                    .param(candidate.id()).param(candidate.kind()).param(candidate.granularity()).param(space)
                    .query(Long.class).single();
            if (n > 0) {
                return true;
            }
        }
        return false;
    }

    void insert(Dataset d, Instant now) {
        jdbc.sql("""
                        INSERT INTO open_dataset (dataset_id, slug, title, description, kind, granularity, variables, k_min,
                            period_from, period_to, status, created_at, updated_at)
                        VALUES (:id, :slug, :title, :description, :kind, :granularity, string_to_array(:variables, ','), :k,
                            :from, :to, :status, :now, :now)
                        """)
                .param("id", d.id()).param("slug", d.slug()).param("title", d.title()).param("description", d.description())
                .param("kind", d.kind()).param("granularity", d.granularity())
                .param("variables", String.join(",", d.variables())).param("k", d.kMin()).param("from", d.from())
                .param("to", d.to()).param("status", d.status()).param("now", utc(now))
                .update();
        replaceSpaces(d);
    }

    /** {@code publisher} solo en el paso a publicado; en el resto de cambios se conserva quién y cuándo publicó. */
    void update(Dataset d, UUID publisher, Instant now) {
        jdbc.sql("""
                        UPDATE open_dataset SET title = :title, description = :description,
                            variables = string_to_array(:variables, ','), k_min = :k, period_to = :to, status = :status,
                            published_at = :publishedAt, published_by = COALESCE(:publisher, published_by), updated_at = :now
                        WHERE dataset_id = :id
                        """)
                .param("title", d.title()).param("description", d.description())
                .param("variables", String.join(",", d.variables())).param("k", d.kMin()).param("to", d.to())
                .param("status", d.status())
                .param("publishedAt", d.publishedAt() == null ? null : utc(d.publishedAt()))
                .param("publisher", publisher, java.sql.Types.OTHER).param("now", utc(now)).param("id", d.id())
                .update();
        replaceSpaces(d);
    }

    private void replaceSpaces(Dataset d) {
        jdbc.sql("DELETE FROM open_dataset_space WHERE dataset_id = ?").param(d.id()).update();
        d.spaceIds().forEach(space -> jdbc.sql("INSERT INTO open_dataset_space (dataset_id, space_id) VALUES (?, ?)")
                .param(d.id()).param(space).update());
    }

    private static Dataset map(ResultSet rs) throws SQLException {
        OffsetDateTime published = rs.getObject("published_at", OffsetDateTime.class);
        return new Dataset(rs.getObject("dataset_id", UUID.class), rs.getString("slug"), rs.getString("title"),
                rs.getString("description"), rs.getString("kind"), rs.getString("granularity"),
                array(rs.getArray("variables")).stream().map(String.class::cast).toList(),
                array(rs.getArray("space_ids")).stream().map(UUID.class::cast).toList(), rs.getInt("k_min"),
                rs.getObject("period_from", LocalDate.class), rs.getObject("period_to", LocalDate.class),
                rs.getString("status"), published == null ? null : published.toInstant());
    }

    private static List<Object> array(Array array) throws SQLException {
        return Arrays.asList((Object[]) array.getArray());
    }

    private static OffsetDateTime utc(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }
}
