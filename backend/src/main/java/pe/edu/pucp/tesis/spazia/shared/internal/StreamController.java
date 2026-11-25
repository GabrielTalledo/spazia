package pe.edu.pucp.tesis.spazia.shared.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * {@code openStream} (03 D-08 L984–L986): flujo SSE único con {@code Cache-Control: no-store}. Exige sesión (INV-05); el
 * filtrado por espacio permitido ocurre en el servidor al repartir cada evento.
 */
@RestController
class StreamController {

    private final LiveHub hub;

    private final ObjectProvider<SpaceAccessPolicy> policy;
    private final ProblemFactory problems;

    StreamController(LiveHub hub, ObjectProvider<SpaceAccessPolicy> policy, ProblemFactory problems) {
        this.hub = hub;
        this.policy = policy;
        this.problems = problems;
    }

    @GetMapping(value = "/api/v1/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<?> stream(@RequestParam(name = "space_id", required = false) UUID spaceId,
                                      @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
                                      HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return ResponseEntity.status(401).build();
        }
        SpaceAccessPolicy p = spaceId == null ? null : policy.getIfAvailable();
        if (p != null) {
            // Con space_id explícito se decide al abrir: 404 si no es visible, 403 si está fuera de alcance (DLT-037).
            switch (p.check(spaceId, Set.of("user", "operator", "admin"))) {
                case NOT_VISIBLE -> {
                    return problems.response(request, 404, null);
                }
                case FORBIDDEN -> {
                    return problems.response(request, 403, null);
                }
                case ALLOWED -> {
                }
            }
        }
        return ResponseEntity.ok().header("Cache-Control", "no-store").contentType(MediaType.TEXT_EVENT_STREAM)
                .body(hub.open(auth, spaceId, parse(lastEventId)));
    }

    private static Long parse(String text) {
        try {
            return text == null || text.isBlank() ? null : Long.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
