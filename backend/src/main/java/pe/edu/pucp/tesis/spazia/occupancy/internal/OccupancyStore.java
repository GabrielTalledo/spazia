package pe.edu.pucp.tesis.spazia.occupancy.internal;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import tools.jackson.databind.JsonNode;

/**
 * SQL de {@code occupancy_count}, {@code occupancy_hour} y {@code occupancy_day} (data-model §3.4). Inserción AP-06 literal; los
 * agregados se recalculan desde los conteos (OC-02, INV-18). {@code n_expected} por hora es 3600 s / {@code vision.every_s}
 * (60 s por defecto de {@code node-config/2}) [SUPUESTO hasta leer la configuración por versión, LOTE-F1-06]; el del día suma las
 * horas con conteos.
 */
@Component
class OccupancyStore {

    enum Outcome { CREATED, REPLACED, DUPLICATE }

    record Bucket(UUID zoneId, Instant hour, LocalDate day) {
    }

    private static final String AP06 = """
            INSERT INTO occupancy_count (space_id, zone_id, ts, count, count_low, count_high, quality, skip_reason, model_version_id,
                config_version, zone_version, node_id, msg_id, ts_skewed, ingested_at, level, confidence)
            VALUES (:space, :zone, :ts, :count, :low, :high, :quality, :skip, :model, :config, :zoneVersion, :node, :msg, :skewed, :now,
                :level, :confidence)
            ON CONFLICT (space_id, zone_id, ts) DO UPDATE SET level = excluded.level, count = excluded.count, count_low = excluded.count_low,
                count_high = excluded.count_high, quality = excluded.quality, skip_reason = excluded.skip_reason,
                model_version_id = excluded.model_version_id, config_version = excluded.config_version,
                zone_version = excluded.zone_version, node_id = excluded.node_id, msg_id = excluded.msg_id,
                ts_skewed = excluded.ts_skewed, ingested_at = excluded.ingested_at, confidence = excluded.confidence
            WHERE occupancy_count.ts_skewed AND NOT excluded.ts_skewed
            """;

    private final JdbcClient jdbc;
    private final int expectedPerHour;

    OccupancyStore(JdbcClient jdbc, @Value("${spazia.ingest.vision-every-s:60}") int visionEverySeconds) {
        this.jdbc = jdbc;
        this.expectedPerHour = 3600 / visionEverySeconds;
    }

    /** Nivel de la captura anterior con nivel de la zona (los conteos nulos no lo tienen y se saltan). */
    String previousLevel(UUID space, UUID zone, Instant ts) {
        return jdbc.sql("SELECT level FROM occupancy_count WHERE space_id = ? AND zone_id = ? AND ts < ? AND level IS NOT NULL "
                        + "ORDER BY ts DESC LIMIT 1")
                .param(space).param(zone).param(utc(ts)).query(String.class).optional().orElse(null);
    }

    /** Conteo no nulo posterior a un instante, con el nivel guardado, para recalcular la cadena de niveles. */
    record Later(Instant ts, int count, String level) {
    }

    /** Nivel guardado de la captura exacta de la zona, o nulo si no lo tiene. */
    String levelAt(UUID space, UUID zone, Instant ts) {
        return jdbc.sql("SELECT level FROM occupancy_count WHERE space_id = ? AND zone_id = ? AND ts = ?")
                .param(space).param(zone).param(utc(ts)).query(String.class).optional().orElse(null);
    }

    /** Conteos no nulos de la zona posteriores a {@code ts}, del más antiguo al más nuevo. */
    java.util.List<Later> laterCounts(UUID space, UUID zone, Instant ts) {
        return jdbc.sql("SELECT ts, count, level FROM occupancy_count WHERE space_id = ? AND zone_id = ? AND ts > ? "
                        + "AND count IS NOT NULL ORDER BY ts")
                .param(space).param(zone).param(utc(ts))
                .query((rs, i) -> new Later(rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getInt(2), rs.getString(3))).list();
    }

    void updateLevel(UUID space, UUID zone, Instant ts, String level) {
        jdbc.sql("UPDATE occupancy_count SET level = ? WHERE space_id = ? AND zone_id = ? AND ts = ?")
                .param(level).param(space).param(zone).param(utc(ts)).update();
    }

    Outcome upsert(NodeMessage m, UUID zone, Instant ts, JsonNode c, UUID model, boolean skewed, Instant now, String level) {
        boolean existed = jdbc.sql("SELECT count(*) FROM occupancy_count WHERE space_id = ? AND zone_id = ? AND ts = ?")
                .param(m.spaceId()).param(zone).param(utc(ts)).query(Long.class).single() > 0;
        int rows = jdbc.sql(AP06)
                .param("space", m.spaceId()).param("zone", zone).param("ts", utc(ts))
                .param("count", small(c.get("count")), Types.SMALLINT).param("low", small(c.get("count_low")), Types.SMALLINT)
                .param("high", small(c.get("count_high")), Types.SMALLINT).param("quality", c.path("quality").asString())
                .param("skip", text(c.get("skip_reason")), Types.VARCHAR).param("model", model, Types.OTHER)
                .param("config", m.configVersion()).param("zoneVersion", c.path("zone_version").asInt())
                .param("node", m.nodeId()).param("msg", m.msgId()).param("skewed", skewed).param("now", utc(now))
                .param("level", level, Types.VARCHAR).param("confidence", confidence(c), Types.REAL).update();
        if (rows == 0) {
            return Outcome.DUPLICATE;
        }
        return existed ? Outcome.REPLACED : Outcome.CREATED;
    }

    void recomputeHour(UUID space, UUID zone, Instant hour, Instant now) {
        jdbc.sql("""
                        INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected, computed_at)
                        SELECT :space, :zone, :from, avg(count)::real, max(count), count(count)::smallint, :expected, :now
                        FROM occupancy_count WHERE space_id = :space AND zone_id = :zone AND ts >= :from AND ts < :to
                        ON CONFLICT (space_id, zone_id, hour) DO UPDATE SET mean = excluded.mean, max = excluded.max,
                            n_valid = excluded.n_valid, n_expected = excluded.n_expected, computed_at = excluded.computed_at
                        """)
                .param("space", space).param("zone", zone).param("from", utc(hour)).param("to", utc(hour.plusSeconds(3600)))
                .param("expected", (short) expectedPerHour).param("now", utc(now))
                .update();
    }

    /** Día civil en la zona del espacio; {@code peak_hour} es la hora local del primer máximo (IND-09). */
    void recomputeDay(UUID space, UUID zone, LocalDate day, ZoneId tz, Instant now) {
        jdbc.sql("""
                        INSERT INTO occupancy_day (space_id, zone_id, day, mean, max, peak_hour, n_valid, n_expected, computed_at)
                        SELECT :space, :zone, :day, avg(count)::real, max(count),
                            (SELECT extract(hour FROM p.ts AT TIME ZONE :tz)::smallint FROM occupancy_count p
                             WHERE p.space_id = :space AND p.zone_id = :zone AND p.ts >= :from AND p.ts < :to AND p.count IS NOT NULL
                             ORDER BY p.count DESC, p.ts LIMIT 1),
                            count(count), count(DISTINCT date_trunc('hour', ts)) * :expected, :now
                        FROM occupancy_count WHERE space_id = :space AND zone_id = :zone AND ts >= :from AND ts < :to
                        ON CONFLICT (space_id, zone_id, day) DO UPDATE SET mean = excluded.mean, max = excluded.max,
                            peak_hour = excluded.peak_hour, n_valid = excluded.n_valid, n_expected = excluded.n_expected,
                            computed_at = excluded.computed_at
                        """)
                .param("space", space).param("zone", zone).param("day", day).param("tz", tz.getId())
                .param("from", utc(day.atStartOfDay(tz).toInstant())).param("to", utc(day.plusDays(1).atStartOfDay(tz).toInstant()))
                .param("expected", expectedPerHour).param("now", utc(now))
                .update();
    }

    private static Short small(JsonNode n) {
        return n == null || n.isNull() ? null : (short) n.asInt();
    }

    /** Confianza media del conteo (ADR-0024 P3); nula sin detecciones o con {@code skipped}/{@code error}, nunca 0 (INV-03). */
    static Float confidence(JsonNode c) {
        JsonNode n = c.get("confidence");
        String quality = c.path("quality").asString("");
        if (n == null || !n.isNumber() || "skipped".equals(quality) || "error".equals(quality)) {
            return null;
        }
        double v = n.asDouble();
        return v < 0 || v > 1 ? null : (float) v;
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.asString();
    }

    static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
