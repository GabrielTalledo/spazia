package pe.edu.pucp.tesis.spazia.audit.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.internal.LogQueryAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.logging.TraceIds;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Consulta de auditoría (solo admin, FE-91, DLT-019) y de registros de la aplicación (operator en sus espacios y admin, FE-112, AP-17,
 * CP-27). Solo lectura: la interfaz no edita ni borra auditoría. El alcance del operador se decide aquí, en el servidor (INV-05, DLT-037).
 */
@RestController
class LogController {

    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> LEVELS = Set.of("debug", "info", "warn", "error");

    private final LogQueryAccess access;
    private final LogQueries queries;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;

    LogController(LogQueryAccess access, LogQueries queries, SpaceAccessPolicy policy, ProblemFactory problems) {
        this.access = access;
        this.queries = queries;
        this.policy = policy;
        this.problems = problems;
    }

    @GetMapping("/api/v1/audit-logs")
    ResponseEntity<?> auditLogs(@RequestParam(name = "space_id", required = false) String spaceId,
                                @RequestParam(name = "actor_id", required = false) String actorId,
                                @RequestParam(required = false) String action, @RequestParam(required = false) String from,
                                @RequestParam(required = false) String to, @RequestParam(required = false) String cursor,
                                @RequestParam(required = false) Integer limit, HttpServletRequest request) {
        Caller caller = access.caller();
        if (!caller.admin()) {
            return problems.response(request, "none".equals(caller.role()) ? 401 : 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        UUID space = uuid("space_id", spaceId, issues);
        UUID actor = uuid("actor_id", actorId, issues);
        Instant start = instant("from", from, issues);
        Instant end = instant("to", to, issues);
        Cursor c = cursor(cursor, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        return ResponseEntity.ok(page(queries.audit(new LogQueries.AuditFilter(space, actor, action, start, end), c, clamp(limit))));
    }

    @GetMapping("/api/v1/app-logs")
    ResponseEntity<?> appLogs(@RequestParam(name = "space_id", required = false) String spaceId,
                              @RequestParam(name = "correlation_id", required = false) String correlationId,
                              @RequestParam(name = "msg_id", required = false) String msgId,
                              @RequestParam(required = false) String level, @RequestParam(required = false) String from,
                              @RequestParam(required = false) String to, @RequestParam(required = false) String cursor,
                              @RequestParam(required = false) Integer limit, HttpServletRequest request) {
        Caller caller = access.caller();
        if (!STAFF.contains(caller.role())) {
            return problems.response(request, "none".equals(caller.role()) ? 401 : 403, null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        UUID space = uuid("space_id", spaceId, issues);
        UUID msg = uuid("msg_id", msgId, issues);
        UUID correlation = null;
        if (correlationId != null && (correlation = TraceIds.parse(correlationId)) == null) {
            issues.add(new FieldIssue("correlation_id", "Debe ser un identificador de correlación o un traceparent válido."));
        }
        if (level != null && !LEVELS.contains(level)) {
            issues.add(new FieldIssue("level", "Debe ser debug, info, warn o error."));
        }
        Instant start = instant("from", from, issues);
        Instant end = instant("to", to, issues);
        Cursor c = cursor(cursor, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        List<UUID> scope = null;
        if (!caller.admin()) {
            if (space != null) {
                SpaceAccessPolicy.Decision d = policy.check(space, STAFF);
                if (d != SpaceAccessPolicy.Decision.ALLOWED) {
                    return problems.response(request, d == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
                }
            }
            scope = access.assignedSpaces(caller.userId());
            if (scope.isEmpty()) {
                return ResponseEntity.ok(page(new LogQueries.Page(List.of(), null)));
            }
        }
        return ResponseEntity.ok(page(queries.appLogs(
                new LogQueries.AppLogFilter(space, scope, correlation, msg, level, start, end), c, clamp(limit))));
    }

    private static java.util.Map<String, Object> page(LogQueries.Page p) {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("items", p.items());
        body.put("next_cursor", p.nextCursor());
        return body;
    }

    private static int clamp(Integer limit) {
        return limit == null ? 50 : Math.max(1, Math.min(100, limit));
    }

    private static UUID uuid(String field, String value, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue(field, "Debe ser un identificador UUID."));
            return null;
        }
    }

    private static Instant instant(String field, String value, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (RuntimeException e) {
            issues.add(new FieldIssue(field, "Debe ser una fecha y hora con zona (ISO 8601)."));
            return null;
        }
    }

    private static Cursor cursor(String value, List<FieldIssue> issues) {
        if (value == null) {
            return null;
        }
        try {
            return Cursor.decode(value);
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("cursor", "El cursor no es válido."));
            return null;
        }
    }
}
