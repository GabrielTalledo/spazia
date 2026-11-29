package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.assistant.api.ProposedActionHandler.ActionRejected;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parámetros de {@code create_notice} (SPEC-028 §2.1, T-21): {@code AssistantDraftRequest} más {@code publish_at} opcional. Todo lo que
 * no cumpla el esquema o las reglas de audiencia de un aviso se rechaza con un mensaje para la persona.
 */
record NoticeActionInput(String kind, String summary, Instant startsAt, Instant endsAt, UUID closureId, NoticeAudiences.Audience audience,
                         Instant publishAt) {

    private static final Set<String> KINDS = Set.of("info", "closure", "maintenance", "event");
    private static final Set<String> FIELDS = Set.of("kind", "fact", "audience", "publish_at");
    private static final Set<String> FACT_FIELDS = Set.of("summary", "starts_at", "ends_at", "closure_id");

    static NoticeActionInput read(Map<String, Object> params, JsonMapper json) {
        require(FIELDS.containsAll(params.keySet()), "El aviso tiene datos que no se admiten.");
        require(params.get("kind") instanceof String k && KINDS.contains(k), "Elige un tipo de aviso válido.");
        require(params.get("fact") instanceof Map<?, ?> f && FACT_FIELDS.containsAll(f.keySet()), "Describe el hecho del aviso.");
        Map<?, ?> fact = (Map<?, ?>) params.get("fact");
        String summary = fact.get("summary") instanceof String s ? s.strip() : "";
        require(!summary.isEmpty() && summary.length() <= 300, "Describe el hecho en 1 a 300 caracteres.");
        Instant from = instant(fact.get("starts_at"));
        Instant to = instant(fact.get("ends_at"));
        require(from == null || to == null || from.isBefore(to), "El inicio del hecho debe ser anterior a su fin.");
        return new NoticeActionInput((String) params.get("kind"), summary, from, to, uuid(fact.get("closure_id")),
                audience(params.get("audience"), from, to, json), instant(params.get("publish_at")));
    }

    /** Las mismas reglas de audiencia del formulario de avisos: periodo obligatorio y de 31 días como máximo para quienes reservaron. */
    private static NoticeAudiences.Audience audience(Object kind, Instant from, Instant to, JsonMapper json) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("kind", kind);
        node.put("from", from == null ? null : from.toString());
        node.put("to", to == null ? null : to.toString());
        try {
            return NoticeInput.audience(json.valueToTree(node));
        } catch (NoticeInput.Invalid e) {
            throw new ActionRejected("policy_violation", e.issues().getFirst().message());
        }
    }

    private static Instant instant(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(String.valueOf(value)).toInstant();
        } catch (DateTimeParseException e) {
            throw new ActionRejected("policy_violation", "La fecha y hora no es válida.");
        }
    }

    private static UUID uuid(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(String.valueOf(value));
        } catch (IllegalArgumentException e) {
            throw new ActionRejected("target_not_found", "El cierre indicado no existe en este espacio.");
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new ActionRejected("policy_violation", message);
        }
    }
}
