package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.SpaceCreatedFromTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copia las reglas de alerta del perfil de la plantilla al espacio recién creado (FE-81, SPEC-030 R6), en la transacción del alta.
 * El perfil dice «mayor que» o «menor que» un umbral durante N minutos; aquí se vuelve una regla {@code above} o {@code below} con esa
 * permanencia, sin histéresis y con el escalamiento por omisión de las reglas (30 min). Desde aquí las reglas son del espacio.
 */
@Component
class TemplateRuleCopier {

    private static final int ESCALATION_MINUTES = 30;

    private final RuleStore store;
    private final AuditTrail audit;
    private final JsonMapper json;

    TemplateRuleCopier(RuleStore store, AuditTrail audit, JsonMapper json) {
        this.store = store;
        this.audit = audit;
        this.json = json;
    }

    @EventListener
    void on(SpaceCreatedFromTemplate e) {
        for (JsonNode r : json.readTree(e.profileJson()).path("alert_rules")) {
            String variable = r.get("variable").asString();
            boolean above = "gt".equals(r.get("operator").asString());
            double threshold = r.get("threshold").asDouble();
            AlertRule rule = new AlertRule(UUID.randomUUID(), e.spaceId(), "variable", variable, above ? "above" : "below",
                    above ? null : threshold, above ? threshold : null, r.get("duration_minutes").asInt() * 60, 0.0,
                    r.get("severity").asString(), ESCALATION_MINUTES, true, null, "none");
            Short variableId = store.enabledVariableId(e.spaceId(), variable).orElse(null);
            List<FieldIssue> issues = RuleValidator.rule(rule, variableId != null);
            if (!issues.isEmpty()) {
                throw new IllegalStateException("Una regla de la plantilla no es válida: " + issues);
            }
            store.insert(rule, variableId);
            audit.user("alert_rule.created", "alert_rule", rule.alertRuleId(), e.spaceId(), e.actorId(),
                    Map.of("severity", rule.severity(), "enabled", true, "source", "template"));
        }
    }
}
