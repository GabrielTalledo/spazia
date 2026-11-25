package pe.edu.pucp.tesis.spazia.telemetry.internal;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;

/**
 * SQL de {@code reading_minute}, {@code reading_hour} y {@code reading_day} (data-model §3.3). La inserción es AP-06 literal; los
 * agregados se recalculan desde los minutos con {@code INSERT … ON CONFLICT … DO UPDATE} (OC-02), así coinciden con su recálculo (INV-18).
 */
@Component
class ReadingStore {

    /** Resultado de la inserción idempotente de una fila. */
    enum Outcome { CREATED, REPLACED, DUPLICATE }

    /** Un minuto de una variable; las medidas son nulas solo si {@code n = 0} (INV-03). */
    record Minute(Instant ts, Double mean, Double min, Double max, int n, boolean skewed) {
    }

    /** Hora (UTC) y día civil (zona del espacio) que tocó una fila nueva o reemplazada. */
    record Bucket(short variableId, Instant hour, LocalDate day) {
    }

    // AP-06 (data-model §3.3, DLT-023): un reenvío no cambia nada; una fila marcada cede ante la corregida y nunca al revés.
    private static final String AP06 = """
            INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id, ts_skewed, ingested_at)
            VALUES (:space, :variable, :ts, :mean, :min, :max, :n, :node, :msg, :skewed, :now)
            ON CONFLICT (space_id, variable_id, ts) DO UPDATE SET mean = excluded.mean, min = excluded.min, max = excluded.max,
                n = excluded.n, node_id = excluded.node_id, msg_id = excluded.msg_id, ts_skewed = excluded.ts_skewed,
                ingested_at = excluded.ingested_at
            WHERE reading_minute.ts_skewed AND NOT excluded.ts_skewed
            """;

    private static final String AGGREGATE = """
            SELECT COALESCE(sum(mean::float8 * n), 0) AS total, min(min) AS lo, max(max) AS hi,
                   CASE WHEN sum(n) > 0 THEN (sum(mean::float8 * n) / sum(n))::real END AS avg, COALESCE(sum(n), 0)::int AS cnt
            FROM reading_minute
            WHERE space_id = :space AND variable_id = :variable AND ts >= :from AND ts < :to
            """;

    private final JdbcClient jdbc;

    ReadingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Outcome upsert(NodeMessage m, short variableId, Minute r, Instant now) {
        boolean existed = jdbc.sql("""
                        SELECT count(*) FROM reading_minute WHERE space_id = :space AND variable_id = :variable AND ts = :ts
                        """)
                .param("space", m.spaceId()).param("variable", variableId).param("ts", utc(r.ts()))
                .query(Long.class).single() > 0;
        int rows = jdbc.sql(AP06)
                .param("space", m.spaceId()).param("variable", variableId).param("ts", utc(r.ts()))
                .param("mean", r.mean(), Types.REAL).param("min", r.min(), Types.REAL).param("max", r.max(), Types.REAL)
                .param("n", (short) r.n()).param("node", m.nodeId()).param("msg", m.msgId()).param("skewed", r.skewed())
                .param("now", utc(now))
                .update();
        if (rows == 0) {
            return Outcome.DUPLICATE;
        }
        return existed ? Outcome.REPLACED : Outcome.CREATED;
    }

    void recomputeHour(UUID space, short variableId, Instant hour, Instant now) {
        jdbc.sql("""
                        INSERT INTO reading_hour (space_id, variable_id, hour, sum, min, max, mean, n, computed_at)
                        SELECT :space, :variable, :from, a.total, a.lo, a.hi, a.avg, a.cnt, :now FROM (%s) a
                        ON CONFLICT (space_id, variable_id, hour) DO UPDATE SET sum = excluded.sum, min = excluded.min,
                            max = excluded.max, mean = excluded.mean, n = excluded.n, computed_at = excluded.computed_at
                        """.formatted(AGGREGATE))
                .param("space", space).param("variable", variableId)
                .param("from", utc(hour)).param("to", utc(hour.plusSeconds(3600))).param("now", utc(now))
                .update();
    }

    /** El día civil se mide en la zona del espacio (DLT-008), de modo que sus límites son instantes y no días UTC. */
    void recomputeDay(UUID space, short variableId, LocalDate day, ZoneId zone, Instant now) {
        jdbc.sql("""
                        INSERT INTO reading_day (space_id, variable_id, day, sum, min, max, mean, n, computed_at)
                        SELECT :space, :variable, :day, a.total, a.lo, a.hi, a.avg, a.cnt, :now FROM (%s) a
                        ON CONFLICT (space_id, variable_id, day) DO UPDATE SET sum = excluded.sum, min = excluded.min,
                            max = excluded.max, mean = excluded.mean, n = excluded.n, computed_at = excluded.computed_at
                        """.formatted(AGGREGATE))
                .param("space", space).param("variable", variableId).param("day", day)
                .param("from", utc(day.atStartOfDay(zone).toInstant()))
                .param("to", utc(day.plusDays(1).atStartOfDay(zone).toInstant())).param("now", utc(now))
                .update();
    }

    static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
