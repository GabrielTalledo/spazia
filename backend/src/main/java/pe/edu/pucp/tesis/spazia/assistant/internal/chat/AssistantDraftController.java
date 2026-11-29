package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Redactar aviso con el asistente desde el formulario (createAssistantDraft; SPEC-028 R9, R10, INV-09): operator en sus espacios y
 * admin en todos; visible fuera del ámbito → 403, invisible → 404 (DLT-037). Devuelve el borrador guardado, nunca enviado. Admite 30
 * escrituras por minuto y persona (DLT-028).
 */
@RestController
class AssistantDraftController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> KINDS = Set.of("info", "closure", "maintenance", "event");
    private static final Set<String> AUDIENCES = Set.of("space_users", "reservation_range");
    private static final Set<String> FIELDS = Set.of("kind", "fact", "audience");
    private static final Set<String> FACT_FIELDS = Set.of("summary", "starts_at", "ends_at", "closure_id");

    private final DraftWriter writer;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final DraftRateLimit limit;

    AssistantDraftController(DraftWriter writer, SpaceAccessPolicy policy, ProblemFactory problems, DraftRateLimit limit) {
        this.limit = limit;
        this.writer = writer;
        this.policy = policy;
        this.problems = problems;
    }

    @PostMapping("/api/v1/spaces/{space_id}/assistant/drafts")
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody Map<String, Object> body, Authentication auth,
                             HttpServletRequest request) {
        Actor actor = (Actor) auth.getPrincipal();
        if (!STAFF.contains(actor.role())) {
            return problems.response(request, 403, null);
        }
        SpaceAccessPolicy.Decision access = policy.check(spaceId, STAFF);
        if (access != SpaceAccessPolicy.Decision.ALLOWED) {
            return problems.response(request, access == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
        }
        OptionalLong wait = limit.take(actor.userId());
        if (wait.isPresent()) {
            return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(wait.getAsLong()))
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problems.build(request, 429, "rate_limited", null));
        }
        List<FieldIssue> issues = new ArrayList<>();
        DraftWriter.Request parsed = parse(body, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        DraftWriter.Written w = writer.write(spaceId, actor.userId(), actor.role(), parsed);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("notice_id", w.noticeId().toString());
        out.put("title", w.title());
        out.put("body", w.body());
        out.put("status", "draft");
        out.put("assisted", w.assisted());
        out.put("sent", false);
        return ResponseEntity.status(201).body(out);
    }

    /** Valida AssistantDraftRequest; un público por rango exige un intervalo con inicio antes del fin. */
    private static DraftWriter.Request parse(Map<String, Object> body, List<FieldIssue> issues) {
        body.keySet().stream().filter(k -> !FIELDS.contains(k)).forEach(k -> issues.add(new FieldIssue(k, "Campo no admitido.")));
        Object kind = body.get("kind");
        Object audience = body.get("audience");
        if (!(kind instanceof String k) || !KINDS.contains(k)) {
            issues.add(new FieldIssue("kind", "Elige un tipo de aviso válido."));
        }
        if (!(audience instanceof String a) || !AUDIENCES.contains(a)) {
            issues.add(new FieldIssue("audience", "Elige a quién va dirigido el aviso."));
        }
        if (!(body.get("fact") instanceof Map<?, ?> fact)) {
            issues.add(new FieldIssue("fact", "Describe el hecho del aviso."));
            return null;
        }
        fact.keySet().stream().filter(k -> !FACT_FIELDS.contains(k))
                .forEach(k -> issues.add(new FieldIssue("fact." + k, "Campo no admitido.")));
        String summary = fact.get("summary") instanceof String s ? s.strip() : "";
        if (summary.isEmpty() || summary.length() > 300) {
            issues.add(new FieldIssue("fact.summary", "Describe el hecho en 1 a 300 caracteres."));
        }
        Instant from = instant(fact.get("starts_at"), "fact.starts_at", issues);
        Instant to = instant(fact.get("ends_at"), "fact.ends_at", issues);
        UUID closure = null;
        try {
            closure = fact.get("closure_id") instanceof String c ? UUID.fromString(c) : null;
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("fact.closure_id", "El cierre no es válido."));
        }
        if ("reservation_range".equals(audience) && (from == null || to == null || !from.isBefore(to))) {
            issues.add(new FieldIssue("fact.starts_at", "Para avisar a quienes reservaron indica un intervalo válido."));
        }
        return new DraftWriter.Request((String) kind, summary, from, to, closure, (String) audience);
    }

    private static Instant instant(Object value, String field, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse((String) value);
        } catch (DateTimeParseException | ClassCastException e) {
            issues.add(new FieldIssue(field, "La fecha y hora no es válida."));
            return null;
        }
    }
}
