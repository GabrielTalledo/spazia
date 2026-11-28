package pe.edu.pucp.tesis.spazia.identity.internal.switches;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.SessionAssurance;
import pe.edu.pucp.tesis.spazia.shared.SessionResolver;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/** API de interruptores (FE-84, SPEC-019 R16): solo administrador; el cambio exige segundo factor reciente. */
@RestController
@RequestMapping("/api/v1/feature-switches")
class FeatureSwitchController {

    private final FeatureSwitchService service;
    private final SessionAssurance assurance;
    private final ProblemFactory problems;

    FeatureSwitchController(FeatureSwitchService service, SessionAssurance assurance, ProblemFactory problems) {
        this.service = service;
        this.assurance = assurance;
        this.problems = problems;
    }

    @GetMapping
    ResponseEntity<?> list(Authentication auth, HttpServletRequest request) {
        return isAdmin(auth) ? ResponseEntity.ok(Map.of("items", service.all())) : problems.response(request, 403, null);
    }

    @PutMapping("/{key}")
    ResponseEntity<?> put(@PathVariable("key") String key, @RequestBody Map<String, Object> body, Authentication auth,
            HttpServletRequest request) {
        if (!isAdmin(auth)) {
            return problems.response(request, 403, null);
        }
        if (!totpRecent(request)) {
            return problems.response(request, 403, "totp_required", null);
        }
        FeatureSwitch target = Arrays.stream(FeatureSwitch.values()).filter(s -> s.code().equals(key)).findFirst().orElse(null);
        if (target == null) {
            return problems.response(request, 404, null);
        }
        if (!(body.get("enabled") instanceof Boolean enabled) || body.size() != 1) {
            return problems.response(request, 400, null);
        }
        service.set(target, enabled, ((Actor) auth.getPrincipal()).userId());
        return ResponseEntity.ok(service.all().stream().filter(m -> key.equals(m.get("switch_key"))).findFirst().orElseThrow());
    }

    private boolean totpRecent(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies != null && Arrays.stream(cookies).filter(c -> SessionResolver.COOKIE.equals(c.getName())).findFirst()
                .map(c -> assurance.totpRecent(c.getValue())).orElse(false);
    }

    private static boolean isAdmin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_admin"));
    }
}
