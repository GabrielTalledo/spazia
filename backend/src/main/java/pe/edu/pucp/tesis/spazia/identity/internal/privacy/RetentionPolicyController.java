package pe.edu.pucp.tesis.spazia.identity.internal.privacy;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Consulta de la política de retención por tipo de dato (FE-94, RNF-14, 03 §8): solo lectura, igual para toda persona con sesión. El
 * catálogo refleja el inventario de datos personales y las reglas de la purga programada (SD-09); no se edita por la interfaz.
 */
@RestController
class RetentionPolicyController {

    private static final Set<String> ROLES = Set.of("user", "operator", "admin");

    /** Un tipo de dato, su plazo en días (nulo si dura mientras la cuenta esté activa) y cómo se elimina. */
    record Entry(String dataType, String description, Integer retentionDays, String mechanism) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("data_type", dataType);
            m.put("description", description);
            m.put("retention_days", retentionDays);
            m.put("mechanism", mechanism);
            return m;
        }
    }

    static final List<Entry> CATALOG = List.of(
            new Entry("account", "Correo, nombre, color de avatar y rol", null, "account_deletion"),
            new Entry("preferences", "Preferencias de apariencia, canal y consentimientos", null, "account_deletion"),
            new Entry("reservation", "Reservas y asistencia estimada", 365, "scheduled_purge"),
            new Entry("assistant_usage", "Metadatos de uso del asistente", 90, "scheduled_purge"),
            new Entry("assistant_conversation", "Contenido de las conversaciones con el asistente", 30, "scheduled_purge"),
            new Entry("incident", "Incidencias cerradas que reportaste", 730, "scheduled_purge"),
            new Entry("session", "Sesiones vencidas", 0, "scheduled_purge"),
            new Entry("app_log", "Registros de la aplicación", 30, "partition_drop"),
            new Entry("audit_log", "Registro de auditoría", 365, "partition_drop"));

    private final ProblemFactory problems;

    RetentionPolicyController(ProblemFactory problems) {
        this.problems = problems;
    }

    @GetMapping("/api/v1/privacy/retention")
    ResponseEntity<?> retention(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Actor actor)) {
            return problems.response(request, 401, null);
        }
        if (!ROLES.contains(actor.role())) {
            return problems.response(request, 403, null);
        }
        return ResponseEntity.ok(Map.of("items", CATALOG.stream().map(Entry::toMap).toList()));
    }
}
