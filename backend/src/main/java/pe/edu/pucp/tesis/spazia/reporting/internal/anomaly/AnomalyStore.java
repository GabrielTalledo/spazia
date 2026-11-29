package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies.Rule;

/**
 * Tabla {@code anomaly} (SPEC-028 §2.3): toda consulta lleva {@code space_id} (SD-07). El identificador se deriva de espacio, variable,
 * regla e inicio, de modo que un episodio calculado al vuelo y el que luego guarda la tarea diaria son el mismo.
 */
@Component
class AnomalyStore {

    /** Episodio de un espacio, guardado o recién calculado. */
    record Row(UUID anomalyId, UUID spaceId, String variable, AnomalyEngine.Episode episode) {

        static Row of(UUID spaceId, String variable, AnomalyEngine.Episode e) {
            String key = spaceId + "|" + variable + "|" + e.rule().code() + "|" + e.start();
            return new Row(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)), spaceId, variable,
                    new AnomalyEngine.Episode(e.rule(), e.start(), e.end(), e.minutes(), round(e.observed()), round(e.reference()),
                            round(e.threshold()), e.baselineDays()));
        }
    }

    private static final int PURGE_BATCH = 5000;

    private final JdbcClient jdbc;

    AnomalyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Verdadero si el episodio es nuevo; repetir la ventana solo lo actualiza (R2, idempotencia de la tarea). */
    boolean save(Row row) {
        AnomalyEngine.Episode e = row.episode();
        return jdbc.sql("""
                        INSERT INTO anomaly (anomaly_id, space_id, variable_code, rule, started_at, ended_at, minutes, observed, reference,
                            threshold, baseline_days)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (space_id, variable_code, rule, started_at) DO UPDATE SET ended_at = EXCLUDED.ended_at,
                            minutes = EXCLUDED.minutes, observed = EXCLUDED.observed, reference = EXCLUDED.reference,
                            threshold = EXCLUDED.threshold, baseline_days = EXCLUDED.baseline_days
                        RETURNING (xmax = 0)""")
                .param(row.anomalyId()).param(row.spaceId()).param(row.variable()).param(e.rule().code()).param(utc(e.start()))
                .param(utc(e.end())).param(e.minutes()).param(BigDecimal.valueOf(e.observed()))
                .param(BigDecimal.valueOf(e.reference())).param(BigDecimal.valueOf(e.threshold()))
                .param(e.baselineDays() == null ? null : e.baselineDays().shortValue()).query(Boolean.class).single();
    }

    /** Episodios de la variable que empiezan en {@code [from, to)}; {@code variable} nula significa todas. */
    List<Row> find(UUID spaceId, String variable, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT * FROM anomaly WHERE space_id = :s AND started_at >= :f AND started_at < :t
                           AND (:v::text IS NULL OR variable_code = :v) ORDER BY started_at DESC""")
                .param("s", spaceId).param("f", utc(from)).param("t", utc(to)).param("v", variable, java.sql.Types.VARCHAR)
                .query(AnomalyStore::row).list();
    }

    /** Borra por lotes los episodios iniciados antes de {@code before}; es una purga de retención de todos los espacios. */
    void purge(Instant before) {
        int deleted;
        do {
            deleted = jdbc.sql("""
                            DELETE FROM anomaly WHERE anomaly_id IN (SELECT anomaly_id FROM anomaly WHERE started_at < ? LIMIT ?)""")
                    .param(utc(before)).param(PURGE_BATCH).update();
        } while (deleted == PURGE_BATCH);
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        int days = rs.getInt("baseline_days");
        Integer baselineDays = rs.wasNull() ? null : days;
        Rule r = Rule.valueOf(rs.getString("rule").toUpperCase(Locale.ROOT));
        return new Row(rs.getObject("anomaly_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getString("variable_code"),
                new AnomalyEngine.Episode(r, rs.getObject("started_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("ended_at", OffsetDateTime.class).toInstant(), rs.getInt("minutes"),
                        rs.getDouble("observed"), rs.getDouble("reference"), rs.getDouble("threshold"), baselineDays));
    }

    private static double round(double value) {
        return BigDecimal.valueOf(value).setScale(3, RoundingMode.HALF_UP).doubleValue();
    }

    private static OffsetDateTime utc(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
