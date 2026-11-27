package pe.edu.pucp.tesis.spazia.scheduling.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Rutas del planificador (RF-18, FE-118, DLT-017, DLT-036, DLT-037). Las globales escriben solo con {@code admin}; {@code operator}
 * programa por la ruta de su espacio y solo reporte, boletín, aviso y orden (403 para el resto). Un recurso de otro espacio da 404.
 */
@RestController
class TaskController {

    private static final Set<String> STAFF = Set.of("operator", "admin");

    private final TaskStore tasks;
    private final RunStore runs;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final SchedulingProperties props;
    private final ObjectProvider<ScheduledTaskHandler> handlers;

    TaskController(TaskStore tasks, RunStore runs, SpaceAccessPolicy policy, ProblemFactory problems, AuditTrail audit,
                   TransactionTemplate tx, JsonMapper json, Clock clock, SchedulingProperties props,
                   ObjectProvider<ScheduledTaskHandler> handlers) {
        this.handlers = handlers;
        this.tasks = tasks;
        this.runs = runs;
        this.policy = policy;
        this.problems = problems;
        this.audit = audit;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.props = props;
    }

    @GetMapping("/api/v1/scheduled-tasks")
    ResponseEntity<?> listGlobal(@RequestParam(name = "space_id", required = false) UUID spaceId,
                                 @RequestParam(name = "cursor", required = false) String cursor,
                                 @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        if (!isAdmin()) {
            return problems.response(request, 403, null);
        }
        return page(cursor, limit, request, c -> tasks.page(spaceId, c == null ? null : c.ts(), c == null ? null : c.id(), limit + 1),
                TaskStore.Task::createdAt, TaskStore.Task::id, TaskController::view);
    }

    @PostMapping("/api/v1/scheduled-tasks")
    ResponseEntity<?> createGlobal(@RequestBody JsonNode b, HttpServletRequest request) {
        if (!isAdmin()) {
            return problems.response(request, 403, null);
        }
        String scope = TaskRules.text(b, "scope", null);
        UUID spaceId = null;
        if ("space".equals(scope)) {
            try {
                spaceId = UUID.fromString(String.valueOf(TaskRules.text(b, "space_id", null)));
            } catch (IllegalArgumentException e) {
                return problems.response(request, 400, List.of(new FieldIssue("space_id", "Indica el espacio de la tarea.")));
            }
            Optional<ResponseEntity<?>> denied = check(spaceId, request);
            if (denied.isPresent()) {
                return denied.get();
            }
        } else if (!"global".equals(scope)) {
            return problems.response(request, 400, List.of(new FieldIssue("scope", "Usa space o global.")));
        }
        return save(b, null, scope, spaceId, request);
    }

    @PatchMapping("/api/v1/scheduled-tasks/{scheduled_task_id}")
    ResponseEntity<?> updateGlobal(@PathVariable("scheduled_task_id") UUID id, @RequestBody JsonNode b, HttpServletRequest request) {
        if (!isAdmin()) {
            return problems.response(request, 403, null);
        }
        Optional<TaskStore.Task> current = tasks.find(id);
        return current.isEmpty() ? problems.response(request, 404, null)
                : save(b, current.get(), current.get().scope(), current.get().spaceId(), request);
    }

    @GetMapping("/api/v1/scheduled-tasks/{scheduled_task_id}/runs")
    ResponseEntity<?> listRuns(@PathVariable("scheduled_task_id") UUID id, @RequestParam(name = "cursor", required = false) String cursor,
                               @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        Optional<TaskStore.Task> task = tasks.find(id);
        boolean visible = task.isPresent() && (isAdmin() || task.get().spaceId() != null
                && policy.check(task.get().spaceId(), STAFF) == SpaceAccessPolicy.Decision.ALLOWED);
        if (!visible) {
            return isStaff() ? problems.response(request, 404, null) : problems.response(request, 403, null);
        }
        return page(cursor, limit, request, c -> runs.page(id, c == null ? null : c.ts(), c == null ? null : c.id(), limit + 1),
                RunStore.Run::scheduledFor, RunStore.Run::id, TaskController::view);
    }

    @GetMapping("/api/v1/spaces/{space_id}/scheduled-tasks")
    ResponseEntity<?> listSpace(@PathVariable("space_id") UUID spaceId, @RequestParam(name = "cursor", required = false) String cursor,
                                @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(spaceId, request);
        return denied.isPresent() ? denied.get()
                : page(cursor, limit, request, c -> tasks.page(spaceId, c == null ? null : c.ts(), c == null ? null : c.id(), limit + 1),
                TaskStore.Task::createdAt, TaskStore.Task::id, TaskController::view);
    }

    @PostMapping("/api/v1/spaces/{space_id}/scheduled-tasks")
    ResponseEntity<?> createSpace(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode b, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(spaceId, request);
        return denied.isPresent() ? denied.get() : save(b, null, "space", spaceId, request);
    }

    @PatchMapping("/api/v1/spaces/{space_id}/scheduled-tasks/{scheduled_task_id}")
    ResponseEntity<?> updateSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("scheduled_task_id") UUID id,
                                  @RequestBody JsonNode b, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = check(spaceId, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<TaskStore.Task> current = tasks.find(id).filter(t -> spaceId.equals(t.spaceId()));
        return current.isEmpty() ? problems.response(request, 404, null) : save(b, current.get(), "space", spaceId, request);
    }

    private ResponseEntity<?> save(JsonNode b, TaskStore.Task current, String scope, UUID spaceId, HttpServletRequest request) {
        Instant now = clock.instant();
        UUID id = current == null ? UUID.randomUUID() : current.id();
        TaskRules.Merge m = TaskRules.merge(b, current, id, scope, spaceId, actorId(), json, now, props.minPeriodMinutes());
        if (!isAdmin() && (!TaskRules.OPERATOR_KINDS.contains(String.valueOf(m.task().kind()))
                || current != null && !TaskRules.OPERATOR_KINDS.contains(current.kind()))) {
            return problems.response(request, 403, null);
        }
        List<FieldIssue> issues = new java.util.ArrayList<>(m.issues());
        if (issues.isEmpty()) {
            // Cada manejador valida los parámetros de su tipo al guardar (SR-01).
            handlers.orderedStream().filter(h -> h.type().code().equals(m.task().kind())).findFirst()
                    .ifPresent(h -> issues.addAll(h.validate(spaceId, m.task().params())));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        TaskStore.Task t = m.task();
        TaskStore.Task saved = new TaskStore.Task(t.id(), t.scope(), t.spaceId(), t.kind(), t.cronExpr(), t.runAt(), t.title(),
                t.timezone(), t.params(), t.enabled(), TaskRules.next(t, now), t.lastRunAt(), t.createdBy(), t.createdAt());
        tx.executeWithoutResult(s -> {
            if (current == null) {
                tasks.insert(saved);
            } else {
                tasks.update(saved);
            }
            audit.user(current == null ? "scheduled_task.created" : "scheduled_task.updated", "scheduled_task", saved.id(),
                    saved.spaceId(), actorId(), Map.of("kind", saved.kind(), "enabled", saved.enabled()));
        });
        return ResponseEntity.status(current == null ? 201 : 200).body(view(saved));
    }

    private <T> ResponseEntity<?> page(String cursor, int limit, HttpServletRequest request, Function<Cursor, List<T>> query,
                                       Function<T, Instant> ts, Function<T, UUID> id, Function<T, Map<String, Object>> view) {
        if (limit < 1 || limit > 100) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "Usa un tamaño de página entre 1 y 100.")));
        }
        Cursor c;
        try {
            c = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<T> rows = query.apply(c);
        boolean more = rows.size() > limit;
        List<T> items = more ? rows.subList(0, limit) : rows;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items.stream().map(view).toList());
        T last = more ? items.get(items.size() - 1) : null;
        body.put("next_cursor", last == null ? null : new Cursor(ts.apply(last), id.apply(last)).encode());
        return ResponseEntity.ok(body);
    }

    private Optional<ResponseEntity<?>> check(UUID spaceId, HttpServletRequest request) {
        return switch (policy.check(spaceId, STAFF)) {
            case ALLOWED -> Optional.empty();
            case NOT_VISIBLE -> Optional.of(problems.response(request, 404, null));
            case FORBIDDEN -> Optional.of(problems.response(request, 403, null));
        };
    }

    private static Optional<Actor> actor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Actor a ? Optional.of(a) : Optional.empty();
    }

    private static UUID actorId() {
        return actor().map(Actor::userId).orElse(null);
    }

    private static boolean isAdmin() {
        return actor().map(a -> "admin".equals(a.role())).orElse(false);
    }

    private static boolean isStaff() {
        return actor().map(a -> STAFF.contains(a.role())).orElse(false);
    }

    static Map<String, Object> view(TaskStore.Task t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("scheduled_task_id", t.id());
        m.put("scope", t.scope());
        m.put("space_id", t.spaceId());
        m.put("kind", t.kind());
        m.put("cron_expr", t.cronExpr());
        m.put("run_at", t.runAt());
        if (t.title() != null) {
            m.put("title", t.title());
        }
        m.put("timezone", t.timezone());
        m.put("params", t.params());
        m.put("enabled", t.enabled());
        m.put("next_run_at", t.nextRunAt());
        m.put("last_run_at", t.lastRunAt());
        return m;
    }

    static Map<String, Object> view(RunStore.Run r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("task_run_id", r.id());
        m.put("scheduled_for", r.scheduledFor());
        m.put("status", r.status());
        m.put("attempt", r.attempt());
        m.put("started_at", r.startedAt());
        m.put("finished_at", r.finishedAt());
        m.put("error", r.error());
        m.put("retry_at", r.retryAt());
        return m;
    }
}
