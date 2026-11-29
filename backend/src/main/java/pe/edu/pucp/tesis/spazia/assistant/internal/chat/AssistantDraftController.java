package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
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
import pe.edu.pucp.tesis.spazia.assistant.api.NoticeDrafts;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Redactar aviso con el asistente desde el formulario (createAssistantDraft; SPEC-028 R9, R10, INV-09): operator en sus espacios y
 * admin en todos; visible fuera del ámbito → 403, invisible → 404 (DLT-037). Devuelve el borrador guardado, nunca enviado. Admite 30
 * escrituras por minuto y persona (DLT-028). El pedido lo valida el lector único de notification: 400 por campo y 404 si el cierre no es
 * del espacio.
 */
@RestController
class AssistantDraftController {

    private static final Set<String> STAFF = Set.of("operator", "admin");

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
        // Un solo lector (notification): las reglas de audiencia del formulario, incluido el periodo de 31 días, y el cierre del espacio.
        NoticeDrafts.Reading reading = writer.read(spaceId, body);
        if (!reading.ok()) {
            return problems.response(request, reading.status(), reading.issues());
        }
        DraftWriter.Written w = writer.write(spaceId, actor.userId(), actor.role(), reading.fact());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("notice_id", w.noticeId().toString());
        out.put("title", w.title());
        out.put("body", w.body());
        out.put("status", "draft");
        out.put("assisted", w.assisted());
        out.put("sent", false);
        return ResponseEntity.status(201).body(out);
    }
}
