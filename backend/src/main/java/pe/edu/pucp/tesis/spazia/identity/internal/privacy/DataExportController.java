package pe.edu.pucp.tesis.spazia.identity.internal.privacy;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exportar mis datos (ARCO, FE-94, RS-04): {@code GET /me/data-export} entrega el enlace al archivo y su vigencia, y el archivo se genera
 * al pedirlo, solo para la persona de la sesión (INV-05); ningún identificador ajeno llega por la ruta. Cada descarga queda auditada.
 */
@RestController
class DataExportController {

    static final String FILE_PATH = "/api/v1/me/data-export?download=true";
    private static final long VALID_SECONDS = 600;
    private static final Set<String> ROLES = Set.of("user", "operator", "admin");

    private final PrivacyService privacy;
    private final AuditTrail audit;
    private final ProblemFactory problems;
    private final JsonMapper mapper;
    private final Clock clock;

    DataExportController(PrivacyService privacy, AuditTrail audit, ProblemFactory problems, JsonMapper mapper, Clock clock) {
        this.privacy = privacy;
        this.audit = audit;
        this.problems = problems;
        this.mapper = mapper;
        this.clock = clock;
    }

    @GetMapping("/api/v1/me/data-export")
    ResponseEntity<?> export(HttpServletRequest request, @RequestParam(name = "download", defaultValue = "false") boolean download) {
        if (actor() == null) {
            return problems.response(request, SecurityContextHolder.getContext().getAuthentication() == null ? 401 : 403, null);
        }
        if (download) {
            return file(request);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", FILE_PATH);
        body.put("expires_at", OffsetDateTime.now(clock.withZone(ZoneOffset.UTC)).plusSeconds(VALID_SECONDS));
        return ResponseEntity.ok(body);
    }

    private ResponseEntity<?> file(HttpServletRequest request) {
        Actor actor = actor();
        if (actor == null) {
            return problems.response(request, SecurityContextHolder.getContext().getAuthentication() == null ? 401 : 403, null);
        }
        UUID id = actor.userId();
        byte[] json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(privacy.export(id)).getBytes(StandardCharsets.UTF_8);
        audit.user("identity.data.exported", "app_user", id, null, id, Map.of());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("mis-datos.json").build().toString())
                .body(json);
    }

    /** La persona de la petición si su rol puede usar la ruta; {@code null} si no hay sesión o el rol no alcanza. */
    private static Actor actor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Actor actor)) {
            return null;
        }
        return ROLES.contains(actor.role()) ? actor : null;
    }
}
