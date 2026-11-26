package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.ETags;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Latidos y eventos del nodo (R28, FE-101, OC-02): {@code listHeartbeats} y {@code listNodeEvents} con cursor {@code (ts, id)} de
 * {@code shared}, más recientes primero. Se conserva más tiempo del que se consulta: la consulta se limita a 30 días. El {@code operator}
 * solo ve los de nodos de sus espacios (404 si no).
 */
@RestController
class NodeTelemetryController {

    static final Duration WINDOW = Duration.ofDays(30);
    /** Métricas agregables del latido: el nombre público es también la columna (lista cerrada, nunca texto del cliente). */
    private static final Set<String> METRICS = Set.of("cpu_pct", "mem_pct", "disk_pct", "soc_temp_c", "queue_depth",
            "inference_p95_ms", "valid_capture_ratio");
    private static final int DEFAULT_LIMIT = 50;

    private final JdbcClient jdbc;
    private final NodeStore nodes;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final JsonMapper json;
    private final Clock clock;

    NodeTelemetryController(JdbcClient jdbc, NodeStore nodes, NodeAccess access, ProblemFactory problems, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.nodes = nodes;
        this.access = access;
        this.problems = problems;
        this.json = json;
        this.clock = clock;
    }

    @GetMapping("/api/v1/nodes/{node_id}/heartbeats")
    ResponseEntity<?> heartbeats(@PathVariable("node_id") UUID nodeId, @RequestParam(name = "from", required = false) String from,
                                 @RequestParam(name = "to", required = false) String to,
                                 @RequestParam(name = "cursor", required = false) String cursor,
                                 @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        return page(nodeId, from, to, cursor, limit, request, """
                SELECT ts, msg_id, uptime_s, cpu_pct, mem_pct, disk_pct, soc_temp_c, throttled, queue_depth, link_type, rssi_dbm,
                       inference_p95_ms, valid_capture_ratio
                FROM node_heartbeat WHERE node_id = :node AND ts >= :from AND ts <= :to
                """, null, "ts", "msg_id", "ts DESC, msg_id DESC", rs -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ts", rs.getObject("ts", OffsetDateTime.class).toInstant().toString());
                    m.put("uptime_s", rs.getInt("uptime_s"));
                    m.put("cpu_pct", rs.getDouble("cpu_pct"));
                    m.put("mem_pct", rs.getDouble("mem_pct"));
                    m.put("disk_pct", rs.getDouble("disk_pct"));
                    m.put("soc_temp_c", rs.getDouble("soc_temp_c"));
                    m.put("throttled", rs.getBoolean("throttled"));
                    m.put("queue_depth", rs.getInt("queue_depth"));
                    m.put("link_type", rs.getString("link_type"));
                    m.put("rssi_dbm", rs.getObject("rssi_dbm") == null ? null : rs.getInt("rssi_dbm"));
                    m.put("inference_p95_ms", rs.getObject("inference_p95_ms") == null ? null : rs.getDouble("inference_p95_ms"));
                    m.put("valid_capture_ratio", rs.getObject("valid_capture_ratio") == null ? null : rs.getDouble("valid_capture_ratio"));
                    return m;
                });
    }

    /** Serie agregada de una métrica de latido (SPEC-009 R10/R11): cubeta por amplitud, huecos nulos con n = 0, acotada a 30 días. */
    @GetMapping("/api/v1/nodes/{node_id}/heartbeats/series")
    ResponseEntity<?> metricSeries(@PathVariable("node_id") UUID nodeId, @RequestParam(name = "metric", required = false) String metric,
                                   @RequestParam(name = "from", required = false) String from,
                                   @RequestParam(name = "to", required = false) String to,
                                   @RequestHeader(name = "If-None-Match", required = false) String ifNoneMatch,
                                   HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (nodes.find(nodeId).filter(n -> access.visible(caller, n)).isEmpty()) {
            return problems.response(request, 404, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        Instant now = clock.instant();
        Instant end = parse("to", to, now, issues);
        Instant start = parse("from", from, end.minus(Duration.ofHours(24)), issues);
        if (metric == null || !METRICS.contains(metric)) {
            issues.add(new FieldIssue("metric", "Elige una métrica: " + String.join(", ", new java.util.TreeSet<>(METRICS)) + "."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        Instant floor = now.minus(WINDOW);
        Instant lower = start.isBefore(floor) ? floor : start;
        if (!lower.isBefore(end)) {
            return problems.response(request, 422, List.of(new FieldIssue("from", "El inicio debe ser anterior al fin.")));
        }
        long bucket = bucketSeconds(Duration.between(lower, end));
        Map<Long, double[]> found = new HashMap<>();
        jdbc.sql("SELECT floor(extract(epoch FROM ts) / :b)::bigint AS k, avg(" + metric + ")::float8, min(" + metric + ")::float8, max("
                        + metric + ")::float8, count(" + metric + ") FROM node_heartbeat WHERE node_id = :n AND ts >= :from AND ts < :to GROUP BY k")
                .param("b", bucket).param("n", nodeId).param("from", utc(lower)).param("to", utc(end))
                .query(rs -> {
                    found.put(rs.getLong(1), new double[] {rs.getDouble(2), rs.getDouble(3), rs.getDouble(4), rs.getLong(5)});
                });
        List<Map<String, Object>> points = new ArrayList<>();
        for (long k = Math.floorDiv(lower.getEpochSecond(), bucket); k * bucket < end.getEpochSecond(); k++) {
            double[] v = found.get(k);
            boolean empty = v == null || v[3] == 0;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ts", Instant.ofEpochSecond(k * bucket).toString());
            m.put("mean", empty ? null : v[0]);
            m.put("min", empty ? null : v[1]);
            m.put("max", empty ? null : v[2]);
            m.put("n", empty ? 0 : (int) v[3]);
            points.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metric);
        out.put("bucket_s", bucket);
        out.put("from", lower.toString());
        out.put("to", end.toString());
        out.put("points", points);
        String text = json.writeValueAsString(out);
        return ETags.respond(text, ETags.of(text), ifNoneMatch);
    }

    /** ≤ 24 h → 5 min (288), ≤ 7 d → 1 h (168), ≤ 30 d → 6 h (120): siempre ≤ 500 puntos (SPEC-009 §2). */
    static long bucketSeconds(Duration span) {
        return span.compareTo(Duration.ofHours(24)) <= 0 ? 300 : span.compareTo(Duration.ofDays(7)) <= 0 ? 3600 : 21600;
    }

    @GetMapping("/api/v1/nodes/{node_id}/events")
    ResponseEntity<?> events(@PathVariable("node_id") UUID nodeId, @RequestParam(name = "from", required = false) String from,
                             @RequestParam(name = "to", required = false) String to,
                             @RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "kind", required = false) String kind,
                             @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        return page(nodeId, from, to, cursor, limit, request, """
                SELECT node_event_id, message_type, kind, command_id, payload::text AS payload, sent_at, received_at AS ts, ts_skewed
                FROM node_event WHERE node_id = :node AND received_at >= :from AND received_at <= :to
                """ + (kind == null || kind.isBlank() ? "" : " AND kind = :kind"), kind, "ts", "node_event_id", "received_at DESC, node_event_id DESC", rs -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("message_type", rs.getString("message_type"));
                    m.put("kind", rs.getString("kind"));
                    m.put("command_id", rs.getObject("command_id", UUID.class));
                    m.put("detail", json.readTree(rs.getString("payload")));
                    m.put("sent_at", rs.getObject("sent_at", OffsetDateTime.class).toInstant().toString());
                    m.put("received_at", rs.getObject("ts", OffsetDateTime.class).toInstant().toString());
                    m.put("ts_skewed", rs.getBoolean("ts_skewed"));
                    return m;
                });
    }

    @FunctionalInterface
    private interface Mapper {
        Map<String, Object> map(java.sql.ResultSet rs) throws java.sql.SQLException;
    }

    private ResponseEntity<?> page(UUID nodeId, String from, String to, String cursor, Integer limit, HttpServletRequest request,
                                   String base, String kind, String tsColumn, String idColumn, String order, Mapper mapper) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (nodes.find(nodeId).filter(n -> access.visible(caller, n)).isEmpty()) {
            return problems.response(request, 404, null);
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        List<FieldIssue> issues = new ArrayList<>();
        Instant now = clock.instant();
        Instant lower = parse("from", from, now.minus(WINDOW), issues);
        Instant upper = parse("to", to, now, issues);
        if (size < 1 || size > 100) {
            issues.add(new FieldIssue("limit", "El tamaño de página va de 1 a 100."));
        }
        Cursor before = null;
        try {
            before = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("cursor", "El cursor no es válido."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        // Se consulta hasta 30 días atrás aunque se conserve más (decisión 7 del lote).
        Instant floor = now.minus(WINDOW);
        String sql = base + (before == null ? "" : " AND (" + order.split(" DESC")[0] + ", " + order.split(", ")[1].split(" ")[0]
                + ") < (:cts, :cid)") + " ORDER BY " + order + " LIMIT :limit";
        JdbcClient.StatementSpec spec = jdbc.sql(sql).param("node", nodeId).param("from", utc(lower.isBefore(floor) ? floor : lower))
                .param("to", utc(upper)).param("limit", size + 1);
        if (before != null) {
            spec = spec.param("cts", utc(before.ts())).param("cid", before.id());
        }
        if (kind != null && !kind.isBlank()) {
            spec = spec.param("kind", kind);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Cursor> keys = new ArrayList<>();
        spec.query(rs -> {
            rows.add(mapper.map(rs));
            keys.add(new Cursor(rs.getObject(tsColumn, OffsetDateTime.class).toInstant(), rs.getObject(idColumn, UUID.class)));
        });
        boolean more = rows.size() > size;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", more ? rows.subList(0, size) : rows);
        out.put("next_cursor", more ? keys.get(size - 1).encode() : null);
        return ResponseEntity.ok(out);
    }

    private static Instant parse(String name, String text, Instant fallback, List<FieldIssue> issues) {
        if (text == null) {
            return fallback;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(name, "La fecha debe estar en formato UTC (RFC 3339)."));
            return fallback;
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
