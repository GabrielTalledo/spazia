package pe.edu.pucp.tesis.spazia.scheduling.internal;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reglas de alta y cambio de tareas (SD-09, DLT-017, DLT-036): combina el cuerpo con la tarea vigente, valida la expresión periódica o
 * la fecha fija en la zona de la tarea y calcula la próxima ventana. {@code operator} solo programa reporte, boletín, aviso y orden.
 */
final class TaskRules {

    static final Set<String> OPERATOR_KINDS = Set.of("report", "bulletin", "notice", "command");
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private TaskRules() {
    }

    /** Resultado de combinar: la tarea propuesta (sin {@code next_run_at}) y los problemas por campo. */
    record Merge(TaskStore.Task task, List<FieldIssue> issues) {
    }

    static Merge merge(JsonNode b, TaskStore.Task c, UUID id, String scope, UUID spaceId, UUID actor, JsonMapper json, Instant now,
                       long minPeriodMinutes) {
        List<FieldIssue> e = new ArrayList<>();
        String kind = text(b, "kind", c == null ? null : c.kind());
        TaskType type = null;
        try {
            type = TaskType.fromCode(String.valueOf(kind));
        } catch (IllegalArgumentException ex) {
            e.add(new FieldIssue("kind", "Elige un tipo de tarea del catálogo."));
        }
        if (type != null && type.globalOnly() && !"global".equals(scope)) {
            e.add(new FieldIssue("kind", "Este tipo de tarea solo existe con alcance global."));
        }
        if ("global".equals(scope) && Set.of("report", "bulletin").contains(kind)) {
            e.add(new FieldIssue("scope", "Los reportes y boletines pertenecen a un espacio."));
        }
        String tz = text(b, "timezone", c == null ? TaskSchedule.DEFAULT_ZONE.getId() : c.timezone());
        ZoneId zone = TaskSchedule.DEFAULT_ZONE;
        try {
            zone = ZoneId.of(String.valueOf(tz));
        } catch (DateTimeException ex) {
            e.add(new FieldIssue("timezone", "Usa una zona horaria válida, por ejemplo America/Lima."));
        }
        boolean cronGiven = b.has("cron_expr");
        boolean runAtGiven = b.has("run_at");
        String cron = cronGiven ? text(b, "cron_expr", null) : runAtGiven ? null : c == null ? null : c.cronExpr();
        Instant runAt = runAtGiven ? instant(b.path("run_at"), e) : cronGiven ? null : c == null ? null : c.runAt();
        if ((cron == null) == (runAt == null)) {
            e.add(new FieldIssue("cron_expr", "Indica una expresión periódica o una fecha fija, no ambas."));
        } else if (cron != null) {
            cronIssues(cron, zone, now, minPeriodMinutes, e);
        } else if (!runAt.isAfter(now) && (c == null || !runAt.equals(c.runAt()))) {
            e.add(new FieldIssue("run_at", "La fecha fija debe ser futura."));
        }
        String title = text(b, "title", c == null ? null : c.title());
        if (title != null && (title.isBlank() || title.length() > 80)) {
            e.add(new FieldIssue("title", "El nombre debe tener entre 1 y 80 caracteres."));
        }
        Map<String, Object> params = c == null ? Map.of() : c.params();
        if (b.has("params")) {
            if (b.path("params").isObject()) {
                params = json.convertValue(b.path("params"), MAP);
            } else {
                e.add(new FieldIssue("params", "Los parámetros deben ser un objeto."));
            }
        }
        boolean enabled = b.path("enabled").isBoolean() ? b.path("enabled").asBoolean() : c == null || c.enabled();
        TaskStore.Task t = new TaskStore.Task(id, scope, spaceId, kind, cron, runAt, title, tz, params, enabled, null,
                c == null ? null : c.lastRunAt(), c == null ? actor : c.createdBy(), c == null ? now : c.createdAt());
        return new Merge(t, e);
    }

    /** Próxima ventana de la tarea combinada. */
    static Instant next(TaskStore.Task t, Instant now) {
        return t.cronExpr() != null ? TaskSchedule.nextAfter(t.cronExpr(), ZoneId.of(t.timezone()), now) : t.runAt();
    }

    private static void cronIssues(String cron, ZoneId zone, Instant now, long minPeriod, List<FieldIssue> e) {
        try {
            if (TaskSchedule.shortestGap(cron, zone, now).compareTo(Duration.ofMinutes(minPeriod)) < 0) {
                e.add(new FieldIssue("cron_expr", "La tarea no puede repetirse más de una vez cada " + minPeriod + " minutos."));
            }
        } catch (IllegalArgumentException ex) {
            e.add(new FieldIssue("cron_expr", "Usa cinco campos: minuto, hora, día, mes y día de la semana."));
        }
    }

    private static Instant instant(JsonNode n, List<FieldIssue> e) {
        if (n.isNull()) {
            return null;
        }
        try {
            return Instant.parse(n.asString());
        } catch (DateTimeParseException ex) {
            e.add(new FieldIssue("run_at", "Usa una fecha y hora con zona, por ejemplo 2026-12-01T08:00:00-05:00."));
            return null;
        }
    }

    static String text(JsonNode b, String key, String fallback) {
        JsonNode n = b.path(key);
        if (n.isMissingNode()) {
            return fallback;
        }
        return n.isString() ? n.asString() : n.isNull() ? null : "?";
    }
}
