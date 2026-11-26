package pe.edu.pucp.tesis.spazia.occupancy.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.OccupancySnapshot;
import pe.edu.pucp.tesis.spazia.shared.OccupancyView;

/** Ocupación vigente del espacio (RF-14): última captura de cada zona de las últimas 24 horas; suma de conteos y nivel más alto. */
@Component
class OccupancyViewImpl implements OccupancyView {

    private static final Map<String, Integer> RANK = Map.of("low", 1, "medium", 2, "high", 3);
    /** De mejor a peor calidad de captura (enum de occupancy/1). */
    private static final List<String> QUALITY = List.of("ok", "low_confidence", "degraded_light", "fallback", "skipped", "error");

    private record Row(Integer count, Integer low, Integer high, String level, Instant ts, String quality) {
    }

    private final JdbcClient jdbc;

    OccupancyViewImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<OccupancySnapshot> latest(UUID spaceId) {
        List<Row> rows = jdbc.sql("""
                        SELECT DISTINCT ON (zone_id) count, count_low, count_high, level, ts, quality FROM occupancy_count
                        WHERE space_id = ? AND ts > now() - interval '24 hours' ORDER BY zone_id, ts DESC
                        """)
                .param(spaceId)
                .query((rs, i) -> new Row((Integer) rs.getObject(1), (Integer) rs.getObject(2), (Integer) rs.getObject(3),
                        rs.getString(4), rs.getObject(5, OffsetDateTime.class).toInstant(), rs.getString(6)))
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Instant ts = rows.stream().map(Row::ts).max(Instant::compareTo).orElseThrow();
        return Optional.of(new OccupancySnapshot(sum(rows, 0), sum(rows, 1), sum(rows, 2),
                rows.stream().map(Row::level).filter(l -> l != null).max((a, b) -> RANK.get(a) - RANK.get(b)).orElse(null), ts,
                rows.stream().map(Row::quality).filter(q -> QUALITY.contains(q)).max((a, b) -> QUALITY.indexOf(a) - QUALITY.indexOf(b))
                        .orElse(null)));
    }

    /** Suma de los valores no nulos; nulo si ninguna zona tiene dato (INV-03: nunca 0 por falta). */
    private static Integer sum(List<Row> rows, int field) {
        Integer total = null;
        for (Row r : rows) {
            Integer v = field == 0 ? r.count() : field == 1 ? r.low() : r.high();
            if (v != null) {
                total = (total == null ? 0 : total) + v;
            }
        }
        return total;
    }
}
