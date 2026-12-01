package pe.edu.pucp.tesis.spazia.recommendation.api.query;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/**
 * Recomendaciones vigentes para el asistente (T-02), con las mismas reglas de protección solar e hidratación que la vista del espacio.
 */
@Component
public class RecommendationQuery {

    private static final Duration STALE = Duration.ofMinutes(15);

    private final JdbcClient jdbc;
    private final ReadingsView readings;
    private final Clock clock;

    RecommendationQuery(JdbcClient jdbc, ReadingsView readings, Clock clock) {
        this.jdbc = jdbc;
        this.readings = readings;
        this.clock = clock;
    }

    public List<Map<String, Object>> current(UUID spaceId) {
        Instant now = clock.instant();
        Double uv = fresh(spaceId, "uv_index", now);
        Double temp = fresh(spaceId, "temperature", now);
        Double hum = fresh(spaceId, "relative_humidity", now);
        List<Map<String, Object>> out = new ArrayList<>();
        if (uv == null && temp == null) {
            out.add(item(spaceId, "no_recent_data", "info", "Aún no hay datos recientes de las condiciones.", now));
            return out;
        }
        if (uv != null && uv >= 3) {
            String level = ComfortIndex.uvLevel(uv).ordinal() >= ComfortIndex.Level.HIGH.ordinal() ? "warning" : "caution";
            out.add(item(spaceId, "sunscreen", level, "Usa protector solar.", now));
        }
        if (uv != null && uv >= 6) {
            out.add(item(spaceId, "sunglasses", "caution", "Lleva lentes con filtro UV y gorra.", now));
        }
        if (uv != null && uv >= 8) {
            out.add(item(spaceId, "long_sleeves", "warning", "Cúbrete con ropa de manga larga.", now));
        }
        if (temp != null) {
            ComfortIndex.Level heat = ComfortIndex.compute(null, temp, hum, null).heatLevel();
            boolean high = heat.ordinal() >= ComfortIndex.Level.HIGH.ordinal();
            if (heat.ordinal() >= ComfortIndex.Level.MODERATE.ordinal()) {
                out.add(item(spaceId, "hydration", high ? "warning" : "caution", "Hidrátate con frecuencia.", now));
            }
            if (high || uv != null && uv >= 8) {
                out.add(item(spaceId, "shade_break", "warning", "Haz pausas a la sombra.", now));
            }
        }
        return out;
    }

    private Double fresh(UUID spaceId, String code, Instant now) {
        return readings.latest(spaceId, code).filter(l -> l.ts().isAfter(now.minus(STALE)))
                .map(l -> ((Number) l.value()).doubleValue()).orElse(null);
    }

    /** El texto propio del espacio reemplaza al genérico si no usa marcadores. */
    private Map<String, Object> item(UUID spaceId, String code, String level, String fallback, Instant now) {
        String text = jdbc.sql("SELECT text FROM recommendation_text WHERE space_id = ? AND recommendation_code = ?")
                .param(spaceId).param(code).query(String.class).optional().filter(t -> !t.contains("{")).orElse(fallback);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("level", level);
        m.put("message", text);
        m.put("valid_until", now.plus(STALE).toString());
        return m;
    }
}
