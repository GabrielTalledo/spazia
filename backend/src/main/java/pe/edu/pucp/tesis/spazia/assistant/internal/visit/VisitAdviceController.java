package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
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
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.FixedWindowLimit;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;

/** getVisitAdvice (CAMBIO-019): cualquier rol con acceso al espacio; 10 consultas por minuto y persona. */
@RestController
class VisitAdviceController {

    private static final Set<String> ALL = Set.of("user", "operator", "admin");
    private static final int PER_MINUTE = 10;

    private final VisitAdviser adviser;
    private final SpaceAccessPolicy policy;
    private final PublicSpaceQuery spaces;
    private final ProblemFactory problems;
    private final FixedWindowLimit limit;

    VisitAdviceController(VisitAdviser adviser, SpaceAccessPolicy policy, PublicSpaceQuery spaces, ProblemFactory problems,
                          FixedWindowLimit limit) {
        this.adviser = adviser;
        this.policy = policy;
        this.spaces = spaces;
        this.problems = problems;
        this.limit = limit;
    }

    @PostMapping("/api/v1/spaces/{space_id}/visit-advice")
    ResponseEntity<?> advise(@PathVariable("space_id") UUID spaceId, Authentication auth, HttpServletRequest request) {
        SpaceAccessPolicy.Decision access = policy.check(spaceId, ALL);
        if (access != SpaceAccessPolicy.Decision.ALLOWED) {
            return problems.response(request, access == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
        }
        if (!spaces.isActive(spaceId)) {
            return problems.response(request, 404, null);
        }
        Actor actor = (Actor) auth.getPrincipal();
        OptionalLong wait = limit.take("ai", "visit:" + actor.userId(), PER_MINUTE, Duration.ofMinutes(1));
        if (wait.isPresent()) {
            return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(wait.getAsLong()))
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problems.build(request, 429, "rate_limited", null));
        }
        VisitAdviser.Advice advice = adviser.advise(spaceId, actor.userId(), actor.role());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("answer", advice.answer());
        out.put("source", advice.source());
        out.put("generated_at", advice.generatedAt().toString());
        return ResponseEntity.ok(out);
    }
}
