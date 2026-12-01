package pe.edu.pucp.tesis.spazia.alerting.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.alerting.internal.RuleStore.RecipientRule;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/** Reglas de alerta y de destinatarios del espacio (FE-43, RF-12, RF-13): solo operador y administrador, con auditoría de cada cambio. */
@RestController
class RuleController {

    private final RuleStore store;
    private final AlertAccess access;
    private final AuditTrail audit;
    private final TransactionTemplate tx;

    RuleController(RuleStore store, AlertAccess access, AuditTrail audit, TransactionTemplate tx) {
        this.store = store;
        this.access = access;
        this.audit = audit;
        this.tx = tx;
    }

    @GetMapping("/api/v1/spaces/{space_id}/alert-rules")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        return denied.isPresent() ? denied.get() : ResponseEntity.ok(store.forSpace(spaceId).stream().map(AlertViews::rule).toList());
    }

    @PostMapping("/api/v1/spaces/{space_id}/alert-rules")
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode b, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        return denied.isPresent() ? denied.get() : save(merge(UUID.randomUUID(), spaceId, b, null), request, true);
    }

    @PatchMapping("/api/v1/spaces/{space_id}/alert-rules/{alert_rule_id}")
    ResponseEntity<?> update(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_rule_id") UUID id, @RequestBody JsonNode b,
                             HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        var current = store.find(spaceId, id);
        return current.isEmpty() ? access.notFound(request) : save(merge(id, spaceId, b, current.get()), request, false);
    }

    static AlertRule merge(UUID id, UUID spaceId, JsonNode b, AlertRule c) {
        Double hysteresis = RuleValidator.number(b, "hysteresis", c == null ? Double.valueOf(0) : c.hysteresis());
        return new AlertRule(id, spaceId, RuleValidator.text(b, "source", c == null ? null : c.source()),
                RuleValidator.text(b, "variable", c == null ? null : c.variableCode()),
                RuleValidator.text(b, "operator", c == null ? null : c.operator()),
                RuleValidator.number(b, "threshold_low", c == null ? null : c.thresholdLow()),
                RuleValidator.number(b, "threshold_high", c == null ? null : c.thresholdHigh()),
                RuleValidator.integer(b, "hold_seconds", c == null ? 0 : c.holdSeconds()),
                hysteresis == null ? Double.NaN : hysteresis,
                RuleValidator.text(b, "severity", c == null ? null : c.severity()),
                RuleValidator.integer(b, "escalation_minutes", c == null ? 30 : c.escalationMinutes()),
                RuleValidator.bool(b, "enabled", c == null || c.enabled()), c == null ? null : c.occupancyRatio(),
                RuleValidator.text(b, "local_alarm", c == null ? "none" : c.localAlarm()),
                RuleValidator.freeText(b, "response_steps", c == null ? null : c.responseSteps()),
                RuleValidator.freeText(b, "consequence", c == null ? null : c.consequence()));
    }

    private ResponseEntity<?> save(AlertRule r, HttpServletRequest request, boolean created) {
        Short variableId = r.variableCode() == null ? null : store.enabledVariableId(r.spaceId(), r.variableCode()).orElse(null);
        List<FieldIssue> issues = RuleValidator.rule(r, variableId != null);
        if (!issues.isEmpty()) {
            return access.badRequest(request, issues);
        }
        tx.executeWithoutResult(s -> {
            if (created) {
                store.insert(r, variableId);
            } else {
                store.update(r, variableId);
            }
            audit.user(created ? "alert_rule.created" : "alert_rule.updated", "alert_rule", r.alertRuleId(), r.spaceId(), access.actorId(),
                    Map.of("severity", r.severity(), "enabled", r.enabled()));
        });
        return ResponseEntity.status(created ? 201 : 200).body(AlertViews.rule(r));
    }

    @GetMapping("/api/v1/spaces/{space_id}/recipient-rules")
    ResponseEntity<?> listRecipients(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        return denied.isPresent() ? denied.get()
                : ResponseEntity.ok(store.recipientsForSpace(spaceId).stream().map(AlertViews::recipient).toList());
    }

    @PostMapping("/api/v1/spaces/{space_id}/recipient-rules")
    ResponseEntity<?> createRecipient(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode b, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        return denied.isPresent() ? denied.get() : saveRecipient(spaceId, mergeRecipient(UUID.randomUUID(), b, null), null, request);
    }

    @PatchMapping("/api/v1/spaces/{space_id}/recipient-rules/{recipient_rule_id}")
    ResponseEntity<?> updateRecipient(@PathVariable("space_id") UUID spaceId, @PathVariable("recipient_rule_id") UUID id,
                                      @RequestBody JsonNode b, HttpServletRequest request) {
        var denied = access.check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        var current = store.findRecipient(spaceId, id);
        return current.isEmpty() ? access.notFound(request)
                : saveRecipient(spaceId, mergeRecipient(id, b, current.get()), current.get(), request);
    }

    private static RecipientRule mergeRecipient(UUID id, JsonNode b, RecipientRule c) {
        return new RecipientRule(id, RuleValidator.text(b, "stage", c == null ? null : c.stage()),
                RuleValidator.text(b, "min_severity", c == null ? null : c.minSeverity()),
                RuleValidator.text(b, "target_role", c == null ? null : c.targetRole()),
                RuleValidator.text(b, "channel", c == null ? null : c.channel()),
                // Opcionales en el contrato; las columnas son NOT NULL y un NULL explícito no toma su valor por defecto (DLT-015).
                RuleValidator.text(b, "quiet_start", c == null ? "22:00" : c.quietStart()),
                RuleValidator.text(b, "quiet_end", c == null ? "07:00" : c.quietEnd()), RuleValidator.bool(b, "enabled", c == null || c.enabled()),
                RuleValidator.text(b, "target_user_id", c == null ? null : c.targetUserId()),
                RuleValidator.bool(b, "quiet_enabled", c == null || c.quietEnabled()));
    }

    /** La persona se comprueba solo si cambia ella o el rol: así se puede apagar una regla cuya persona ya perdió el acceso. */
    private boolean ineligiblePerson(UUID spaceId, RecipientRule r, RecipientRule current) {
        if (r.targetUserId() == null || current != null && r.targetUserId().equals(current.targetUserId())
                && r.targetRole().equals(current.targetRole())) {
            return false;
        }
        return !store.eligiblePerson(spaceId, UUID.fromString(r.targetUserId()), r.targetRole());
    }

    private ResponseEntity<?> saveRecipient(UUID spaceId, RecipientRule r, RecipientRule current, HttpServletRequest request) {
        boolean created = current == null;
        List<FieldIssue> issues = RuleValidator.recipient(r);
        if (issues.isEmpty() && ineligiblePerson(spaceId, r, current)) {
            issues.add(new FieldIssue("target_user_id", "Elige una persona con ese rol y acceso al espacio."));
        }
        if (!issues.isEmpty()) {
            return access.badRequest(request, issues);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("stage", r.stage());
        detail.put("channel", r.channel());
        tx.executeWithoutResult(s -> {
            if (created) {
                store.insertRecipient(spaceId, r);
            } else {
                store.updateRecipient(spaceId, r);
            }
            audit.user(created ? "recipient_rule.created" : "recipient_rule.updated", "recipient_rule", r.recipientRuleId(), spaceId,
                    access.actorId(), detail);
        });
        return ResponseEntity.status(created ? 201 : 200).body(AlertViews.recipient(r));
    }
}
