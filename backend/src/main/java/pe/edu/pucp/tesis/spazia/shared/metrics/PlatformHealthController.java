package pe.edu.pucp.tesis.spazia.shared.metrics;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** {@code getPlatformHealth} (FE-92, D-19): solo el administrador; las claves siguen el contrato OpenAPI (snake_case). */
@RestController
class PlatformHealthController {

    private final PlatformHealthService service;
    private final ProblemFactory problems;

    PlatformHealthController(PlatformHealthService service, ProblemFactory problems) {
        this.service = service;
        this.problems = problems;
    }

    @GetMapping("/api/v1/platform-health")
    ResponseEntity<?> platformHealth(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean admin = auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_admin"));
        if (!admin) {
            return problems.response(request, 403, null);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body(service.snapshot()));
    }

    static Map<String, Object> body(PlatformHealth health) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generated_at", health.generatedAt().toString());
        out.put("slos", health.slos().stream().map(PlatformHealthController::slo).toList());
        out.put("metrics", health.metrics());
        out.put("alarms", health.alarms().stream().map(a -> alarm(a.name(), a.state(), a.since())).toList());
        Map<String, Object> probe = new LinkedHashMap<>();
        probe.put("last_ok_at", health.probe().lastOkAt() == null ? null : health.probe().lastOkAt().toString());
        probe.put("status", health.probe().status());
        out.put("probe", probe);
        return out;
    }

    private static Map<String, Object> slo(PlatformHealth.Slo s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", s.code());
        out.put("name", s.name());
        out.put("target", s.target());
        out.put("value", s.value());
        out.put("unit", s.unit());
        out.put("window", s.window());
        out.put("met", s.met());
        return out;
    }

    private static Map<String, Object> alarm(String name, String state, Instant since) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("state", state);
        out.put("since", since == null ? null : since.toString());
        return out;
    }
}
