package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.ValidationNodes;

/**
 * Representación de campañas y sesiones de validación (ValidationCampaign y ValidationSession del OpenAPI, FE-69). La cobertura es la
 * real: sesiones con conteo manual sobre las planificadas, sin extrapolar (SPEC-024 R12); un dato ausente es nulo, nunca 0 (INV-03).
 */
@Component
class ValidationViews {

    private final ValidationStore store;
    private final ValidationNodes nodes;

    ValidationViews(ValidationStore store, ValidationNodes nodes) {
        this.nodes = nodes;
        this.store = store;
    }

    Map<String, Object> campaign(ValidationStore.Campaign c, boolean withSessions) {
        List<ValidationStore.Session> sessions = store.sessions(c.spaceId(), c.campaignId());
        List<ValidationStore.Session> scored = sessions.stream().filter(s -> s.manual() != null).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("campaign_id", c.campaignId());
        out.put("space_id", c.spaceId());
        out.put("node_id", c.nodeId());
        out.put("name", c.name());
        out.put("state", c.state());
        out.put("model_version", c.modelVersionId() == null ? null : nodes.modelLabel(c.modelVersionId()).orElse(null));
        out.put("zones_version", c.zonesVersion());
        out.put("sessions_planned", sessions.size());
        out.put("sessions_with_manual", scored.size());
        out.put("coverage", ValidationScoring.campaignCoverage(scored.size(), sessions.size()));
        out.put("mae", ValidationScoring.mean(scored.stream().map(ValidationStore.Session::mae).toList()));
        out.put("mape", ValidationScoring.mean(scored.stream().map(ValidationStore.Session::mape).toList()));
        out.put("created_at", c.createdAt().toString());
        if (withSessions) {
            out.put("sessions", sessions.stream().map(ValidationViews::session).toList());
        }
        return out;
    }

    static Map<String, Object> session(ValidationStore.Session s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", s.sessionId());
        out.put("starts_at", s.startsAt().toString());
        out.put("duration_s", s.durationS());
        out.put("state", s.state());
        out.put("manual_counts", s.manual());
        Map<String, Object> auto = null;
        if (s.auto() != null) {
            auto = new LinkedHashMap<>();
            for (var e : s.auto().entrySet()) {
                auto.put(e.getKey(), e.getValue().get("mean"));
            }
        }
        out.put("auto_mean", auto);
        out.put("mae", s.manual() == null ? null : s.mae());
        out.put("coverage", s.manual() == null ? null : s.coverage());
        return out;
    }
}
