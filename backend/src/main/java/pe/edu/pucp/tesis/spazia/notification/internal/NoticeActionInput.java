package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionRejected;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.json.JsonMapper;

/**
 * Único lector de {@code AssistantDraftRequest} (SPEC-028 §2.1 y §2.2): lo usan el borrador del formulario ({@code createAssistantDraft})
 * y {@code create_notice} de T-21, que además admite {@code publish_at}. Aplica las reglas de audiencia del formulario de avisos
 * (SPEC-021 R4, R5) y devuelve cada problema por campo con un mensaje para la persona.
 */
record NoticeActionInput(String kind, String summary, Instant startsAt, Instant endsAt, UUID closureId, NoticeAudiences.Audience audience,
                         Instant publishAt) {

    /** Campo del cierre: su problema se traduce a {@code target_not_found} en T-21 y a 404 en el borrador. */
    static final String CLOSURE_FIELD = "fact.closure_id";
    static final String CLOSURE_MISSING = "El cierre indicado no existe en este espacio.";

    private static final Set<String> KINDS = Set.of("info", "closure", "maintenance", "event");
    private static final Set<String> FIELDS = Set.of("kind", "fact", "audience");
    private static final Set<String> ACTION_FIELDS = Set.of("kind", "fact", "audience", "publish_at");
    private static final Set<String> FACT_FIELDS = Set.of("summary", "starts_at", "ends_at", "closure_id");

    /** Lectura con sus problemas; {@code input} es nulo si hay alguno. */
    record Parsed(NoticeActionInput input, List<FieldIssue> issues) {
    }

    /** T-21: el primer problema se vuelve el rechazo que la persona y el modelo leen. */
    static NoticeActionInput read(Map<String, Object> params, JsonMapper json) {
        Parsed parsed = parse(params, true, json);
        if (!parsed.issues().isEmpty()) {
            FieldIssue first = parsed.issues().getFirst();
            throw new ActionRejected(CLOSURE_FIELD.equals(first.field()) ? "target_not_found" : "policy_violation", first.message());
        }
        return parsed.input();
    }

    static Parsed parse(Map<String, Object> params, boolean withPublishAt, JsonMapper json) {
        List<FieldIssue> issues = new ArrayList<>();
        Set<String> fields = withPublishAt ? ACTION_FIELDS : FIELDS;
        params.keySet().stream().filter(k -> !fields.contains(k)).forEach(k -> issues.add(new FieldIssue(k, "Campo no admitido.")));
        if (!(params.get("kind") instanceof String k) || !KINDS.contains(k)) {
            issues.add(new FieldIssue("kind", "Elige un tipo de aviso válido."));
        }
        if (!(params.get("fact") instanceof Map<?, ?> fact)) {
            issues.add(new FieldIssue("fact", "Describe el hecho del aviso."));
            return new Parsed(null, issues);
        }
        fact.keySet().stream().filter(k -> !FACT_FIELDS.contains(k))
                .forEach(k -> issues.add(new FieldIssue("fact." + k, "Campo no admitido.")));
        String summary = fact.get("summary") instanceof String s ? s.strip() : "";
        if (summary.isEmpty() || summary.length() > 300) {
            issues.add(new FieldIssue("fact.summary", "Describe el hecho en 1 a 300 caracteres."));
        } else if (summary.indexOf('\u0000') >= 0) {
            issues.add(new FieldIssue("fact.summary", "El texto tiene caracteres no admitidos."));
        }
        Instant from = instant(fact.get("starts_at"), "fact.starts_at", issues);
        Instant to = instant(fact.get("ends_at"), "fact.ends_at", issues);
        if (from != null && to != null && !from.isBefore(to)) {
            issues.add(new FieldIssue("fact.ends_at", "El inicio del hecho debe ser anterior a su fin."));
        }
        UUID closure = uuid(fact.get("closure_id"), issues);
        Instant publishAt = withPublishAt ? instant(params.get("publish_at"), "publish_at", issues) : null;
        NoticeAudiences.Audience audience = audience(params.get("audience"), from, to, json, issues);
        NoticeActionInput input = issues.isEmpty()
                ? new NoticeActionInput((String) params.get("kind"), summary, from, to, closure, audience, publishAt) : null;
        return new Parsed(input, issues);
    }

    /** Las mismas reglas de audiencia del formulario de avisos: periodo obligatorio y de 31 días como máximo para quienes reservaron. */
    private static NoticeAudiences.Audience audience(Object kind, Instant from, Instant to, JsonMapper json, List<FieldIssue> issues) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("kind", kind);
        node.put("from", from == null ? null : from.toString());
        node.put("to", to == null ? null : to.toString());
        try {
            return NoticeInput.audience(json.valueToTree(node));
        } catch (NoticeInput.Invalid e) {
            FieldIssue issue = e.issues().getFirst();
            // El periodo sale de las fechas del hecho: el problema se señala en la fecha que falta o en el fin, junto al campo.
            String field = "audience".equals(issue.field()) ? from == null ? "fact.starts_at" : "fact.ends_at" : "audience";
            boolean reported = issues.stream().anyMatch(i -> i.field().equals(field));
            if (!reported) {
                issues.add(new FieldIssue(field, issue.message()));
            }
            return null;
        }
    }

    private static Instant instant(Object value, String field, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(String.valueOf(value)).toInstant();
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(field, "La fecha y hora no es válida."));
            return null;
        }
    }

    private static UUID uuid(Object value, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(String.valueOf(value));
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue(CLOSURE_FIELD, CLOSURE_MISSING));
            return null;
        }
    }
}
