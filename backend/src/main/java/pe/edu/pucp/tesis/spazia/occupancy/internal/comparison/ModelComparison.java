package pe.edu.pucp.tesis.spazia.occupancy.internal.comparison;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Exactitud del conteo por versión del modelo (SPEC-028 R8, FE-71): una muestra es una zona de una sesión con conteo automático y manual;
 * es acierto si difieren como máximo en la tolerancia. Solo son comparables las campañas del mismo espacio y versión de zonas.
 */
@Component
class ModelComparison {

    /** Fila de sesión de una campaña; sin sesiones, los conteos son nulos. */
    record Campaign(UUID campaignId, UUID spaceId, int zonesVersion, String modelVersion, UUID sessionId, Map<String, Double> auto,
                    Map<String, Double> manual) {
    }

    record Row(String modelVersion, int campaigns, int sessions, int n, int hits, double accuracy, double ciLow, double ciHigh,
               Double mae, double coverage) {
    }

    record Result(boolean comparable, List<Row> rows) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ModelComparison(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Solo administración la usa, que ve todos los espacios; la unión conserva {@code space_id} (SD-07). */
    List<Campaign> campaigns(Collection<UUID> ids) {
        return jdbc.sql("""
                        SELECT c.campaign_id, c.space_id, c.zones_version, m.name || '@' || m.version AS model_version,
                               s.session_id, s.auto_counts::text AS auto_counts, s.manual_counts::text AS manual_counts
                          FROM validation_campaign c
                          LEFT JOIN model_version m ON m.model_version_id = c.model_version_id
                          LEFT JOIN validation_session s ON s.space_id = c.space_id AND s.campaign_id = c.campaign_id
                         WHERE c.campaign_id IN (:ids)""")
                .param("ids", ids)
                .query(this::campaign).list();
    }

    private Campaign campaign(ResultSet rs, int i) throws SQLException {
        return new Campaign(rs.getObject("campaign_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getInt("zones_version"),
                rs.getString("model_version"), rs.getObject("session_id", UUID.class), counts(rs.getString("auto_counts"), "mean"),
                counts(rs.getString("manual_counts"), null));
    }

    private Map<String, Double> counts(String text, String field) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (text != null) {
            json.readTree(text).properties().forEach(zone -> {
                JsonNode value = field == null ? zone.getValue() : zone.getValue().path(field);
                if (value.isNumber()) {
                    out.put(zone.getKey(), value.asDouble());
                }
            });
        }
        return out;
    }

    static Result evaluate(List<Campaign> campaigns, int tolerance) {
        Map<String, List<Campaign>> byModel = new LinkedHashMap<>();
        campaigns.stream().filter(c -> c.modelVersion() != null).sorted(java.util.Comparator.comparing(Campaign::modelVersion))
                .forEach(c -> byModel.computeIfAbsent(c.modelVersion(), k -> new ArrayList<>()).add(c));
        List<Row> rows = new ArrayList<>();
        byModel.forEach((model, list) -> {
            int n = 0;
            int hits = 0;
            int paired = 0;
            double error = 0;
            for (Campaign c : list) {
                int before = n;
                for (Map.Entry<String, Double> zone : c.manual().entrySet()) {
                    Double auto = c.auto().get(zone.getKey());
                    if (auto != null) {
                        double difference = Math.abs(auto - zone.getValue());
                        n++;
                        hits += difference <= tolerance ? 1 : 0;
                        error += difference;
                    }
                }
                paired += n > before ? 1 : 0;
            }
            if (n > 0) {
                Wilson.Interval ci = Wilson.of(hits, n);
                long total = list.stream().filter(c -> c.sessionId() != null).count();
                rows.add(new Row(model, (int) list.stream().map(Campaign::campaignId).distinct().count(), paired, n, hits,
                        round((double) hits / n), round(ci.low()), round(ci.high()), round(error / n),
                        round((double) paired / total)));
            }
        });
        boolean comparable = campaigns.stream().map(c -> c.spaceId() + "/" + c.zonesVersion()).distinct().count() <= 1;
        return new Result(comparable, rows);
    }

    private static double round(double value) {
        return Math.round(value * 10_000) / 10_000.0;
    }
}
