package pe.edu.pucp.tesis.spazia.reporting.internal.summary;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Fila de {@code report_summary} (FE-115): un resumen por reporte; regenerar lo reemplaza mientras no esté publicado. */
@Component
class SummaryStore {

    record Row(UUID id, UUID reportId, UUID spaceId, String contentHash, String status, List<Map<String, Object>> paragraphs,
               int unverifiedCount, String model, String promptVersion, boolean cached, Instant generatedAt, Instant publishedAt,
               int regenerationsToday, LocalDate regenerationsDay, Map<String, Object> insights) {
    }

    private static final String COLUMNS = "report_summary_id, report_id, space_id, content_hash, status, paragraphs::text, "
            + "unverified_count, model, prompt_version, cached, generated_at, published_at, regenerations_today, regenerations_day, "
            + "insights::text";

    private final JdbcClient jdbc;
    private final JsonMapper mapper;

    SummaryStore(JdbcClient jdbc, JsonMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    Optional<Row> find(UUID reportId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM report_summary WHERE report_id = :r").param("r", reportId)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getString(5), read(rs.getString(6)), rs.getInt(7), rs.getString(8), rs.getString(9),
                        rs.getBoolean(10), rs.getTimestamp(11).toInstant(),
                        rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant(), rs.getInt(13),
                        rs.getDate(14).toLocalDate(), readObject(rs.getString(15))))
                .optional();
    }

    /** Inserta o reemplaza el resumen no publicado; falso si el resumen ya está publicado y no se toca. */
    boolean save(Row r, UUID by, BigDecimal costUsd, Instant now) {
        return jdbc.sql("""
                INSERT INTO report_summary (report_summary_id, report_id, space_id, content_hash, status, paragraphs, unverified_count,
                                            model, prompt_version, cached, cost_usd, generated_by, generated_at, regenerations_today,
                                            regenerations_day, insights)
                VALUES (:id, :rep, :sp, :h, :st, CAST(:p AS jsonb), :u, :m, :pv, :c, :cost, :by, :at, :rt, :rd, CAST(:i AS jsonb))
                ON CONFLICT (report_id) DO UPDATE SET report_summary_id = :id, content_hash = :h, status = :st, paragraphs = CAST(:p AS jsonb),
                       unverified_count = :u, model = :m, prompt_version = :pv, cached = :c, cost_usd = :cost, generated_by = :by,
                       generated_at = :at, regenerations_today = :rt, regenerations_day = :rd, insights = CAST(:i AS jsonb)
                 WHERE report_summary.status <> 'published'
                """).param("id", r.id()).param("rep", r.reportId()).param("sp", r.spaceId()).param("h", r.contentHash())
                .param("st", r.status()).param("p", mapper.writeValueAsString(r.paragraphs())).param("u", r.unverifiedCount())
                .param("m", r.model()).param("pv", r.promptVersion()).param("c", r.cached()).param("cost", costUsd)
                .param("by", by).param("at", Timestamp.from(now)).param("rt", r.regenerationsToday())
                .param("rd", Date.valueOf(r.regenerationsDay())).param("i", mapper.writeValueAsString(r.insights())).update() == 1;
    }

    /**
     * Publica solo la versión leída ({@code summaryId} cambia al regenerar) y sin cifras sin verificar (el CHECK de la tabla lo
     * exige también); falso si ya no cumple.
     */
    boolean publish(UUID reportId, UUID summaryId, UUID by, Instant now) {
        return jdbc.sql("""
                UPDATE report_summary SET status = 'published', published_by = :by, published_at = :at
                 WHERE report_id = :r AND report_summary_id = :id AND status = 'draft' AND unverified_count = 0
                """).param("by", by).param("at", Timestamp.from(now)).param("r", reportId).param("id", summaryId).update() == 1;
    }

    private Map<String, Object> readObject(String json) {
        return mapper.readValue(json, new TypeReference<Map<String, Object>>() {
        });
    }

    private List<Map<String, Object>> read(String json) {
        return mapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
        });
    }
}
