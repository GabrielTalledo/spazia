package pe.edu.pucp.tesis.spazia.occupancy.internal.quality;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * {@code getCountQuality} (FE-70, SPEC-024 R13, R14): proporción de cada bandera de calidad y de huecos por nodo y día, y la señal de
 * deriva. Un día sin muestras devuelve las proporciones nulas («sin dato»), nunca cero. Rango máximo de 92 días.
 */
@RestController
class CountQualityController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final List<String> FLAGS = List.of("ok", "low_confidence", "degraded_light", "skipped", "fallback", "error");

    private final JdbcClient jdbc;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    CountQualityController(JdbcClient jdbc, SpaceAccessPolicy policy, ProblemFactory problems) {
        this.jdbc = jdbc;
        this.policy = policy;
        this.problems = problems;
    }

    @GetMapping("/api/v1/spaces/{space_id}/count-quality")
    ResponseEntity<?> quality(@PathVariable("space_id") UUID spaceId, @RequestParam("from") String from, @RequestParam("to") String to,
                              @RequestParam(name = "node_id", required = false) UUID nodeId, HttpServletRequest request) {
        switch (policy.check(spaceId, STAFF)) {
            case NOT_VISIBLE -> {
                return problems.response(request, 404, null);
            }
            case FORBIDDEN -> {
                return problems.response(request, 403, null);
            }
            default -> { }
        }
        LocalDate start;
        LocalDate end;
        try {
            start = LocalDate.parse(from);
            end = LocalDate.parse(to);
        } catch (DateTimeParseException e) {
            return problems.response(request, 400, List.of(new FieldIssue("from", "Indica las fechas como AAAA-MM-DD.")));
        }
        if (end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > 92) {
            return problems.response(request, 400, List.of(new FieldIssue("to", "El rango debe ser de 1 a 92 días.")));
        }
        List<Map<String, Object>> items = jdbc.sql("""
                SELECT node_id, day, sum(samples) AS samples, sum(expected_samples) AS expected, sum(ok) AS ok,
                       sum(low_confidence) AS low_confidence, sum(degraded_light) AS degraded_light, sum(skipped) AS skipped,
                       sum(fallback) AS fallback, sum(error) AS error, avg(mean_confidence)::float8 AS mean_confidence,
                       bool_or(drift_suspected) AS drift
                FROM count_quality_day
                WHERE space_id = :space AND day BETWEEN :from AND :to AND (CAST(:node AS uuid) IS NULL OR node_id = CAST(:node AS uuid))
                GROUP BY node_id, day ORDER BY day, node_id
                """).param("space", spaceId).param("from", start).param("to", end).param("node", nodeId)
                .query((rs, i) -> {
                    long samples = rs.getLong("samples");
                    long expected = rs.getLong("expected");
                    Map<String, Object> ratios = new LinkedHashMap<>();
                    for (String flag : FLAGS) {
                        ratios.put(flag, samples == 0 ? null : round((double) rs.getLong(flag) / samples));
                    }
                    ratios.put("missing", expected == 0 ? null : round(Math.max(0, 1.0 - (double) samples / expected)));
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("node_id", rs.getObject("node_id", UUID.class));
                    out.put("day", rs.getObject("day", LocalDate.class).toString());
                    out.put("samples", samples);
                    out.put("expected_samples", expected);
                    out.put("ratios", ratios);
                    double conf = rs.getDouble("mean_confidence");
                    out.put("mean_confidence", rs.wasNull() ? null : round(conf));
                    out.put("drift_suspected", rs.getBoolean("drift"));
                    return out;
                }).list();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("items", items));
    }

    private static double round(double v) {
        return Math.round(v * 10000) / 10000.0;
    }
}
