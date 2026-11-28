package pe.edu.pucp.tesis.spazia.assistant.internal.admin;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Consultas agregadas del panel de IA (FE-116, SPEC-020 R9): solo conteos, tokens, costos, latencias y capas de bloqueo; ninguna
 * consulta lee texto de preguntas ni de respuestas, porque esas tablas no lo guardan (D-10, LLM02). El administrador ve el uso de
 * todos, nunca el contenido de otros.
 */
@Component
class AiUsageStore {

    static final List<String> LAYERS = List.of("prefilter", "intent", "authorization", "output");
    private static final Map<String, String> ROLE_LABELS = Map.of("user", "Usuario", "operator", "Operador", "admin", "Administrador");
    private static final Map<String, String> FEATURE_LABELS =
            Map.of("assistant", "Asistente", "report_summary", "Resumen de reportes", "daily_ops", "Parte diario");

    /** Acumulado de un grupo; los campos coinciden con {@code AiUsageBucket}. */
    static final class Bucket {
        String key = "all";
        String label = "Total";
        long questions;
        long calls;
        long inputTokens;
        long outputTokens;
        long cacheReadTokens;
        long responseCacheHits;
        BigDecimal costUsd = BigDecimal.ZERO;
        BigDecimal reservedUsd = BigDecimal.ZERO;
        Integer p95LatencyMs;
        final Map<String, Long> blocks = new LinkedHashMap<>();
        long refusals;
        long omittedFigures;

        Bucket() {
            LAYERS.forEach(l -> blocks.put(l, 0L));
        }

        Map<String, Object> view(boolean group) {
            Map<String, Object> m = new LinkedHashMap<>();
            if (group) {
                m.put("key", key);
                m.put("label", label);
            }
            long denominator = inputTokens + cacheReadTokens;
            m.put("questions", questions);
            m.put("calls", calls);
            m.put("input_tokens", inputTokens);
            m.put("output_tokens", outputTokens);
            m.put("cache_read_tokens", cacheReadTokens);
            m.put("cache_hit_ratio", denominator == 0 ? null : BigDecimal.valueOf(cacheReadTokens)
                    .divide(BigDecimal.valueOf(denominator), 4, java.math.RoundingMode.HALF_UP));
            m.put("response_cache_hits", responseCacheHits);
            m.put("cost_usd", costUsd);
            m.put("reserved_usd", reservedUsd);
            m.put("p95_latency_ms", p95LatencyMs);
            m.put("blocks_by_layer", blocks);
            m.put("refusals", refusals);
            m.put("omitted_figures", omittedFigures);
            return m;
        }
    }

    private final JdbcClient jdbc;

    AiUsageStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Grupos por día (Lima), espacio, rol o función; con {@code null} devuelve el total en un solo grupo. */
    List<Bucket> usage(String groupBy, Instant from, Instant to, UUID space) {
        Map<String, Bucket> out = new LinkedHashMap<>();
        String qKey = key(groupBy, "q.created_at", "q.space_id", "coalesce(q.role, 'system')", "q.feature");
        String cKey = key(groupBy, "c.ts", "c.space_id", "coalesce(q.role, 'system')", "c.feature");
        String bKey = key(groupBy, "b.ts", "b.space_id", "coalesce(b.role, 'system')", "b.feature");
        jdbc.sql("SELECT k, count(*), coalesce(sum(cost_usd), 0), "
                        + "coalesce(sum(reserved_usd) FILTER (WHERE status = 'reserved'), 0), "
                        + "percentile_disc(0.95) WITHIN GROUP (ORDER BY latency_ms), count(*) FILTER (WHERE status = 'refused'), "
                        + "coalesce(sum(omitted_figures), 0), count(*) FILTER (WHERE feature <> 'assistant' AND status = 'answered' AND steps = 0) "
                        + "FROM (SELECT " + qKey + " AS k, q.* FROM ai_question q WHERE q.created_at >= :f AND q.created_at < :t "
                        + "AND (CAST(:s AS uuid) IS NULL OR q.space_id = :s)) x GROUP BY k")
                .param("f", Timestamp.from(from)).param("t", Timestamp.from(to)).param("s", space)
                .query(rs -> {
                    Bucket b = bucket(out, rs.getString(1));
                    b.questions = rs.getLong(2);
                    b.costUsd = rs.getBigDecimal(3);
                    b.reservedUsd = rs.getBigDecimal(4);
                    b.p95LatencyMs = rs.getObject(5) == null ? null : rs.getInt(5);
                    b.refusals = rs.getLong(6);
                    b.omittedFigures = rs.getLong(7);
                    b.responseCacheHits = rs.getLong(8);
                });
        jdbc.sql("SELECT k, count(*), coalesce(sum(tokens_in), 0), coalesce(sum(tokens_out), 0), coalesce(sum(cache_read_tokens), 0) "
                        + "FROM (SELECT " + cKey + " AS k, c.tokens_in, c.tokens_out, c.cache_read_tokens FROM ai_call c "
                        + "LEFT JOIN ai_question q ON q.ai_question_id = c.ai_question_id WHERE c.ts >= :f AND c.ts < :t "
                        + "AND (CAST(:s AS uuid) IS NULL OR c.space_id = :s)) x GROUP BY k")
                .param("f", Timestamp.from(from)).param("t", Timestamp.from(to)).param("s", space)
                .query(rs -> {
                    Bucket b = bucket(out, rs.getString(1));
                    b.calls = rs.getLong(2);
                    b.inputTokens = rs.getLong(3);
                    b.outputTokens = rs.getLong(4);
                    b.cacheReadTokens = rs.getLong(5);
                });
        jdbc.sql("SELECT k, layer, count(*) FROM (SELECT " + bKey + " AS k, b.layer FROM ai_block_event b WHERE b.ts >= :f AND b.ts < :t "
                        + "AND (CAST(:s AS uuid) IS NULL OR b.space_id = :s)) x GROUP BY k, layer")
                .param("f", Timestamp.from(from)).param("t", Timestamp.from(to)).param("s", space)
                .query(rs -> {
                    Bucket b = bucket(out, rs.getString(1));
                    b.blocks.put(rs.getString(2), rs.getLong(3));
                });
        label(groupBy, out);
        return new ArrayList<>(out.values());
    }

    private static Bucket bucket(Map<String, Bucket> map, String key) {
        Bucket b = map.computeIfAbsent(key, k -> new Bucket());
        b.key = key;
        return b;
    }

    /** Rótulo legible de cada grupo: nombre del espacio, rol o función; la fecha la escribe la web. */
    private void label(String groupBy, Map<String, Bucket> out) {
        if (groupBy == null) {
            return;
        }
        Map<String, String> names = new LinkedHashMap<>();
        if (groupBy.equals("space")) {
            jdbc.sql("SELECT space_id::text, name FROM space").query(rs -> {
                names.put(rs.getString(1), rs.getString(2));
            });
        }
        out.values().forEach(b -> b.label = switch (groupBy) {
            case "space" -> names.getOrDefault(b.key, "Sin espacio");
            case "role" -> ROLE_LABELS.getOrDefault(b.key, "Sistema");
            case "feature" -> FEATURE_LABELS.getOrDefault(b.key, "Otra función");
            default -> b.key;
        });
    }

    /** Expresión de la clave de grupo; solo viene de una lista fija, nunca del texto del pedido. */
    private static String key(String groupBy, String ts, String space, String role, String feature) {
        if (groupBy == null) {
            return "'all'";
        }
        return switch (groupBy) {
            case "day" -> "to_char(" + ts + " AT TIME ZONE 'America/Lima', 'YYYY-MM-DD')";
            case "space" -> "coalesce(" + space + "::text, 'none')";
            case "role" -> role;
            case "feature" -> feature;
            default -> throw new IllegalArgumentException(groupBy);
        };
    }

    /** Preguntas con sus llamadas agregadas, de la más reciente a la más antigua (ix_ai_question_space / brin por fecha). */
    List<Map<String, Object>> calls(Instant from, Instant to, UUID space, String feature, String status, Instant beforeTs, UUID beforeId,
                                    int limit, List<Instant> stamps, List<UUID> ids) {
        return jdbc.sql("""
                SELECT q.ai_question_id, q.created_at, q.feature, q.role, coalesce(s.name, ''), q.status, q.steps, q.tool_calls, q.tools,
                       q.model, q.prompt_version, coalesce(sum(c.tokens_in), 0), coalesce(sum(c.tokens_out), 0),
                       coalesce(sum(c.cache_read_tokens), 0), q.cost_usd, q.latency_ms, q.block_layer, q.omitted_figures
                  FROM ai_question q
                  LEFT JOIN space s ON s.space_id = q.space_id
                  LEFT JOIN ai_call c ON c.ai_question_id = q.ai_question_id
                 WHERE (CAST(:f AS timestamptz) IS NULL OR q.created_at >= :f) AND (CAST(:t AS timestamptz) IS NULL OR q.created_at < :t)
                   AND (CAST(:s AS uuid) IS NULL OR q.space_id = :s) AND (CAST(:feat AS text) IS NULL OR q.feature = :feat)
                   AND (CAST(:st AS text) IS NULL OR q.status = :st)
                   AND (CAST(:bt AS timestamptz) IS NULL OR (q.created_at, q.ai_question_id) < (CAST(:bt AS timestamptz), :bid))
                 GROUP BY q.ai_question_id, s.name
                 ORDER BY q.created_at DESC, q.ai_question_id DESC
                 LIMIT :n
                """).param("f", ts(from)).param("t", ts(to)).param("s", space).param("feat", feature).param("st", status)
                .param("bt", ts(beforeTs)).param("bid", beforeId).param("n", limit)
                .query((rs, i) -> {
                    stamps.add(rs.getTimestamp(2).toInstant());
                    ids.add(rs.getObject(1, UUID.class));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("question_id", rs.getObject(1, UUID.class));
                    m.put("created_at", rs.getTimestamp(2).toInstant());
                    m.put("feature", rs.getString(3));
                    m.put("role", rs.getString(4));
                    m.put("space_name", rs.getString(5));
                    m.put("status", rs.getString(6));
                    m.put("steps", rs.getInt(7));
                    m.put("tool_calls", rs.getInt(8));
                    m.put("tools", tools(rs.getArray(9)));
                    m.put("model", rs.getString(10));
                    m.put("prompt_version", rs.getString(11));
                    m.put("input_tokens", rs.getLong(12));
                    m.put("output_tokens", rs.getLong(13));
                    m.put("cache_read_tokens", rs.getLong(14));
                    m.put("cost_usd", rs.getBigDecimal(15));
                    m.put("latency_ms", rs.getObject(16) == null ? null : rs.getInt(16));
                    m.put("block_layer", rs.getString(17));
                    m.put("omitted_figures", rs.getInt(18));
                    return m;
                }).list();
    }

    List<Map<String, Object>> blocks(Instant from, Instant to, String layer, Instant beforeTs, UUID beforeId, int limit,
                                     List<Instant> stamps, List<UUID> ids) {
        return jdbc.sql("""
                SELECT b.ai_block_event_id, b.ts, b.feature, b.layer, b.reason_code, b.role, s.name
                  FROM ai_block_event b LEFT JOIN space s ON s.space_id = b.space_id
                 WHERE (CAST(:f AS timestamptz) IS NULL OR b.ts >= :f) AND (CAST(:t AS timestamptz) IS NULL OR b.ts < :t)
                   AND (CAST(:l AS text) IS NULL OR b.layer = :l)
                   AND (CAST(:bt AS timestamptz) IS NULL OR (b.ts, b.ai_block_event_id) < (CAST(:bt AS timestamptz), :bid))
                 ORDER BY b.ts DESC, b.ai_block_event_id DESC
                 LIMIT :n
                """).param("f", ts(from)).param("t", ts(to)).param("l", layer).param("bt", ts(beforeTs)).param("bid", beforeId)
                .param("n", limit).query((rs, i) -> {
                    stamps.add(rs.getTimestamp(2).toInstant());
                    ids.add(rs.getObject(1, UUID.class));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ts", rs.getTimestamp(2).toInstant());
                    m.put("feature", rs.getString(3));
                    m.put("layer", rs.getString(4));
                    m.put("reason_code", rs.getString(5));
                    m.put("role", rs.getString(6));
                    m.put("space_name", rs.getString(7));
                    return m;
                }).list();
    }

    private static List<String> tools(java.sql.Array array) throws java.sql.SQLException {
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }
}
