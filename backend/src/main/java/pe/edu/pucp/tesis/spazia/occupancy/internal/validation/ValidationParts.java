package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.ValidationResultReceived;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Acumula las partes de {@code validation.v1} de una sesión (ADR-0024 P3, SPEC-024 R11): guarda por parte solo sumas por zona en
 * {@code validation_session_part}, cuya clave {@code (session_id, part)} impide sumar dos veces una parte repetida (INV-02), y al
 * completar {@code parts} calcula {@code auto_counts} y deja la sesión en {@code captured}. Otro {@code zones_version} la deja
 * {@code failed}, con el motivo auditado. Bloquea la fila de la sesión para que dos partes simultáneas no dejen de ver la última.
 */
@Component
class ValidationParts {

    enum Outcome { PARTIAL, CAPTURED, DUPLICATE, FAILED, IGNORED, REJECTED }

    private static final Logger LOG = LoggerFactory.getLogger(ValidationParts.class);
    private static final TypeReference<Map<String, Map<String, Double>>> SUMS = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final ValidationStore store;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    private final ApplicationEventPublisher audit;

    ValidationParts(JdbcClient jdbc, ValidationStore store, TransactionTemplate tx, JsonMapper json,
                    ApplicationEventPublisher audit) {
        this.audit = audit;
        this.jdbc = jdbc;
        this.store = store;
        this.tx = tx;
        this.json = json;
    }

    Outcome accept(ValidationResultReceived event) {
        Outcome outcome = event.payloadJson() == null ? Outcome.REJECTED : tx.execute(s -> apply(event));
        if (outcome == Outcome.REJECTED || outcome == Outcome.FAILED) {
            LOG.warn("Parte de validación de la sesión {} no aplicada: {}", event.sessionId(), outcome);
        }
        return outcome;
    }

    private Outcome apply(ValidationResultReceived event) {
        record Locked(UUID spaceId, String state, UUID commandId) {
        }
        Locked locked = jdbc.sql("SELECT space_id, state, command_id FROM validation_session WHERE session_id = ? FOR UPDATE")
                .param(event.sessionId()).query((rs, i) -> new Locked(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getObject(3, UUID.class))).optional().orElse(null);
        var campaign = locked == null ? null : store.campaignOfSession(event.sessionId()).orElse(null);
        if (campaign == null || !campaign.nodeId().equals(event.nodeId())
                || (locked.commandId() != null && !locked.commandId().equals(event.commandId()))) {
            return Outcome.REJECTED;
        }
        if (!"sent".equals(locked.state()) && !"scheduled".equals(locked.state())) {
            return Outcome.IGNORED;
        }
        JsonNode body = json.readTree(event.payloadJson());
        int part = body.path("part").asInt(0);
        int parts = body.path("parts").asInt(0);
        JsonNode samples = body.path("samples");
        if (part < 1 || part > parts || parts > 12 || !samples.isArray() || samples.isEmpty() || samples.size() > 60) {
            return Outcome.REJECTED;
        }
        if (body.path("zones_version").asInt(-1) != campaign.zonesVersion()) {
            jdbc.sql("UPDATE validation_session SET state = 'failed' WHERE space_id = ? AND session_id = ?")
                    .param(locked.spaceId()).param(event.sessionId()).update();
            audit.publishEvent(new AuditRequested("occupancy.validation.session_failed", "validation_session", event.sessionId(),
                    locked.spaceId(), null, Map.of("reason", "zones_version_mismatch", "expected", campaign.zonesVersion(),
                            "received", body.path("zones_version").asInt(-1))));
            return Outcome.FAILED;
        }
        int inserted = jdbc.sql("""
                INSERT INTO validation_session_part (space_id, session_id, part, parts, samples, sums)
                VALUES (?, ?, ?, ?, ?, ?::jsonb) ON CONFLICT (session_id, part) DO NOTHING
                """).param(locked.spaceId()).param(event.sessionId()).param((short) part).param((short) parts)
                .param((short) samples.size()).param(json.writeValueAsString(sums(samples))).update();
        if (inserted == 0) {
            return Outcome.DUPLICATE;
        }
        List<String> stored = jdbc.sql("SELECT sums::text FROM validation_session_part WHERE space_id = ? AND session_id = ?")
                .param(locked.spaceId()).param(event.sessionId()).query(String.class).list();
        if (stored.size() < parts) {
            return Outcome.PARTIAL;
        }
        Map<String, Map<String, Object>> auto = merge(stored.stream().map(t -> json.readValue(t, SUMS)).toList());
        Map<String, Double> means = new LinkedHashMap<>();
        auto.forEach((zone, v) -> means.put(zone, ((Number) v.get("mean")).doubleValue()));
        var session = store.sessionById(event.sessionId()).orElseThrow();
        store.saveCapture(event.sessionId(), auto, ValidationScoring.session(means, session.manual()));
        return Outcome.CAPTURED;
    }

    /** Sumas por zona de una parte: {@code sum} y {@code n} de los conteos usables y {@code ok} de los de calidad ok. */
    static Map<String, Map<String, Double>> sums(JsonNode samples) {
        Map<String, Map<String, Double>> acc = new LinkedHashMap<>();
        for (JsonNode sample : samples) {
            String quality = sample.path("quality").asString("");
            if ("skipped".equals(quality) || "error".equals(quality)) {
                continue;
            }
            sample.path("counts").properties().forEach(e -> {
                if (e.getValue().isNumber()) {
                    Map<String, Double> a = acc.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>(Map.of("sum", 0.0, "n", 0.0, "ok", 0.0)));
                    a.merge("sum", e.getValue().asDouble(), Double::sum);
                    a.merge("n", 1.0, Double::sum);
                    a.merge("ok", "ok".equals(quality) ? 1.0 : 0.0, Double::sum);
                }
            });
        }
        return acc;
    }

    /** Resumen por zona de todas las partes: media, muestras y proporción {@code ok}; una zona sin muestras usables no aparece. */
    static Map<String, Map<String, Object>> merge(List<Map<String, Map<String, Double>>> parts) {
        Map<String, double[]> acc = new LinkedHashMap<>();
        parts.forEach(p -> p.forEach((zone, v) -> {
            double[] a = acc.computeIfAbsent(zone, k -> new double[3]);
            a[0] += v.getOrDefault("sum", 0.0);
            a[1] += v.getOrDefault("n", 0.0);
            a[2] += v.getOrDefault("ok", 0.0);
        }));
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        acc.forEach((zone, a) -> {
            if (a[1] > 0) {
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("mean", Math.round(a[0] / a[1] * 1000) / 1000.0);
                v.put("samples", (int) a[1]);
                v.put("ok_ratio", Math.round(a[2] / a[1] * 10000) / 10000.0);
                out.put(zone, v);
            }
        });
        return out;
    }
}
