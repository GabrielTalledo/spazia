package pe.edu.pucp.tesis.spazia.reporting.internal.analysis;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.alerting.api.query.AlertQuery;

/** Umbrales del análisis por espacio (CAMBIO-022): referencia, regla de alerta activa «por encima» o valor personalizado. */
@Service
class AnalysisThresholdService {

    static final String REFERENCE = "reference";
    static final String ALERT_RULE = "alert_rule";
    static final String CUSTOM = "custom";

    /**
     * Criterio del análisis: referencia, rango admitido del valor personalizado y variable del catálogo cuya regla de alerta
     * puede usarse (nulo si no admite regla). UV 6: OMS. Índice de calor 32,2 °C: NWS. Humedad 70 %. Temperatura 32 °C
     * [SUPUESTO, igual al de las plantillas]. Saltos en 15 minutos [SUPUESTO].
     */
    enum Criterion {
        UV("uv", 6, 0.1, 16, (short) 3),
        TEMPERATURE("temperature", 32, -10, 60, (short) 1),
        HEAT_INDEX("heat_index", 32.2, -10, 70, null),
        HUMIDITY("humidity", 70, 0, 100, (short) 2),
        JUMP_TEMPERATURE("jump_temperature", 2, 0.1, 30, null),
        JUMP_HUMIDITY("jump_humidity", 10, 1, 100, null),
        JUMP_UV("jump_uv", 3, 0.1, 16, null);

        final String key;
        final double reference;
        final double min;
        final double max;
        final Short ruleVariable;

        Criterion(String key, double reference, double min, double max, Short ruleVariable) {
            this.key = key;
            this.reference = reference;
            this.min = min;
            this.max = max;
            this.ruleVariable = ruleVariable;
        }

        static Criterion of(Object key) {
            for (Criterion c : values()) {
                if (c.key.equals(key)) {
                    return c;
                }
            }
            return null;
        }
    }

    record Threshold(Criterion criterion, double value, String source, Double alertRuleValue) {
    }

    record Change(Criterion criterion, String source, Double value) {
    }

    private record Stored(String source, Double value) {
    }

    private final JdbcClient jdbc;
    private final AlertQuery alerts;

    AnalysisThresholdService(JdbcClient jdbc, AlertQuery alerts) {
        this.jdbc = jdbc;
        this.alerts = alerts;
    }

    /** Todos los criterios; si la regla elegida ya no existe, el criterio vuelve a la referencia. */
    Map<Criterion, Threshold> thresholds(UUID spaceId) {
        Map<String, Stored> stored = new LinkedHashMap<>();
        jdbc.sql("SELECT criterion, source, value FROM analysis_threshold WHERE space_id = ?").param(spaceId).query(rs -> {
            var value = rs.getBigDecimal(3);
            stored.put(rs.getString(1), new Stored(rs.getString(2), value == null ? null : value.doubleValue()));
        });
        Map<Short, Double> rules = alerts.lowestAboveThresholds(spaceId);
        Map<Criterion, Threshold> out = new LinkedHashMap<>();
        for (Criterion c : Criterion.values()) {
            Double rule = c.ruleVariable == null ? null : rules.get(c.ruleVariable);
            Stored s = stored.get(c.key);
            Threshold t = new Threshold(c, c.reference, REFERENCE, rule);
            if (s != null && CUSTOM.equals(s.source())) {
                t = new Threshold(c, s.value(), CUSTOM, rule);
            } else if (s != null && rule != null) {
                t = new Threshold(c, rule, ALERT_RULE, rule);
            }
            out.put(c, t);
        }
        return out;
    }

    /** Criterios que piden la regla de alerta sin que el espacio tenga una activa «por encima». */
    List<Criterion> withoutRule(UUID spaceId, List<Change> changes) {
        Map<Short, Double> rules = alerts.lowestAboveThresholds(spaceId);
        List<Criterion> out = new ArrayList<>();
        for (Change c : changes) {
            if (ALERT_RULE.equals(c.source()) && (c.criterion().ruleVariable == null || !rules.containsKey(c.criterion().ruleVariable))) {
                out.add(c.criterion());
            }
        }
        return out;
    }

    @Transactional
    public void save(UUID spaceId, List<Change> changes) {
        for (Change c : changes) {
            if (REFERENCE.equals(c.source())) {
                jdbc.sql("DELETE FROM analysis_threshold WHERE space_id = ? AND criterion = ?")
                        .param(spaceId).param(c.criterion().key).update();
                continue;
            }
            jdbc.sql("""
                            INSERT INTO analysis_threshold (space_id, criterion, source, value) VALUES (:s, :c, :o, :v)
                            ON CONFLICT (space_id, criterion) DO UPDATE SET source = excluded.source, value = excluded.value,
                                updated_at = now()""")
                    .param("s", spaceId).param("c", c.criterion().key).param("o", c.source())
                    .param("v", CUSTOM.equals(c.source()) ? c.value() : null, java.sql.Types.NUMERIC).update();
        }
    }
}
