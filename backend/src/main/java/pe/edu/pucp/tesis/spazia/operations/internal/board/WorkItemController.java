package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems.NewWorkItem;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/** Tareas internas del operador y el administrador (FE-15, FE-19; RF-25): por espacio y el tablero de todos los propios. */
@RestController
@RequestMapping("/api/v1")
class WorkItemController extends BoardEndpoint {

    private static final Set<String> FIELDS = Set.of("work_item_id", "space_id", "title", "description", "status", "priority",
            "assignee_id", "alert_id", "due_on", "incident_id", "asset_id", "origin", "closed_at", "checks");
    private static final Set<String> ORIGINS = Set.of("manual", "alert", "incident", "maintenance_plan");

    private final WorkItemService service;
    private final WorkItemQueries queries;

    WorkItemController(WorkItemService service, WorkItemQueries queries, SpaceAccessPolicy policy, ProblemFactory problems) {
        super(policy, problems);
        this.service = service;
        this.queries = queries;
    }

    @GetMapping("/spaces/{space_id}/work-items")
    List<Map<String, Object>> list(@PathVariable("space_id") UUID spaceId, @RequestParam(required = false) String state,
            @RequestParam(name = "assignee_id", required = false) UUID assignee, @RequestParam(required = false) String priority,
            @RequestParam(required = false) String origin, @RequestParam(name = "due_before", required = false) String dueBefore,
            @RequestParam(defaultValue = "100") int limit) {
        require(spaceId, STAFF);
        return queries.details(queries.board(filter(List.of(spaceId), null, state, assignee, priority, origin, dueBefore, null, limit)));
    }

    @GetMapping("/work-items")
    Map<String, Object> board(@RequestParam(name = "space_id", required = false) List<UUID> spaces,
            @RequestParam(defaultValue = "false") boolean mine, @RequestParam(required = false) String state,
            @RequestParam(name = "assignee_id", required = false) UUID assignee, @RequestParam(required = false) String priority,
            @RequestParam(required = false) String origin, @RequestParam(name = "due_before", required = false) String dueBefore,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "100") int limit) {
        Actor actor = actor();
        if (!STAFF.contains(actor.role())) {
            throw forbidden();
        }
        List<UUID> chosen = spaces == null ? List.of() : spaces;
        if (chosen.size() > 50) {
            throw BoardException.invalid("space_id", "Elige como máximo 50 espacios.");
        }
        chosen.forEach(space -> require(space, STAFF));
        UUID assignedTo = chosen.isEmpty() && "operator".equals(actor.role()) ? actor.userId() : null;
        WorkItemQueries.Filter filter = filter(chosen, assignedTo, state, mine ? actor.userId() : assignee, priority, origin, dueBefore,
                after(cursor), limit);
        List<WorkItemQueries.Card> cards = queries.board(filter);
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("items", queries.details(cards));
        page.put("next_cursor", cards.size() < limit ? null
                : new Cursor(cards.getLast().row().createdAt(), cards.getLast().row().id()).encode());
        return page;
    }

    @GetMapping("/spaces/{space_id}/work-items/{work_item_id}")
    Map<String, Object> get(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id) {
        require(spaceId, STAFF);
        return queries.details(List.of(queries.card(spaceId, id).orElseThrow(BoardException::notFound))).getFirst();
    }

    @PostMapping("/spaces/{space_id}/work-items")
    ResponseEntity<Map<String, Object>> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        WorkItemInput.object(body, FIELDS);
        NewWorkItem request = new NewWorkItem(spaceId, WorkItemInput.text(body.get("title"), "title", 1, 120),
                body.has("description") ? WorkItemInput.text(body.get("description"), "description", 0, 2000) : "",
                WorkItems.Priority.valueOf(WorkItemInput.priority(body.get("priority")).toUpperCase(Locale.ROOT)),
                WorkItemInput.date(body.get("due_on"), "due_on"), WorkItemInput.uuid(body.get("assignee_id"), "assignee_id"),
                WorkItemInput.uuid(body.get("alert_id"), "alert_id"), WorkItemInput.uuid(body.get("incident_id"), "incident_id"),
                WorkItemInput.uuid(body.get("asset_id"), "asset_id"), WorkItemInput.checks(body.get("checks"), "checks"));
        String status = WorkItemInput.status(body.get("status"));
        try {
            WorkItemRow row = service.createWithStatus(request, status, actor().userId());
            return ResponseEntity.created(WorkItemService.location(spaceId, row.id())).body(row.view());
        } catch (BoardException e) {
            if ("work_item_already_open".equals(e.code())) {
                // El contrato de createWorkItem no declara 409: un vínculo ya ocupado es un dato inválido de la petición.
                throw BoardException.unprocessable(e.code(), request.alertId() != null ? "alert_id" : "incident_id", e.getMessage());
            }
            throw e;
        }
    }

    /** Cambio parcial: solo se toca lo que viene en el cuerpo; los enlaces de origen no se mueven. */
    @PatchMapping("/spaces/{space_id}/work-items/{work_item_id}")
    Map<String, Object> patch(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        WorkItemInput.object(body, FIELDS);
        if (body.has("checks")) {
            throw BoardException.invalid("checks", "La lista se cambia punto por punto.");
        }
        return service.change(spaceId, id, before -> edit(before, body), actor().userId()).view();
    }

    private static WorkItemRow edit(WorkItemRow w, JsonNode body) {
        fixed(body, "alert_id", w.alertId());
        fixed(body, "incident_id", w.incidentId());
        return w.edited(body.has("title") ? WorkItemInput.text(body.get("title"), "title", 1, 120) : w.title(),
                body.has("description") ? WorkItemInput.text(body.get("description"), "description", 0, 2000) : w.description(),
                body.has("status") ? WorkItemInput.status(body.get("status")) : w.status(),
                body.has("priority") ? WorkItemInput.priority(body.get("priority")) : w.priority(),
                body.has("assignee_id") ? WorkItemInput.uuid(body.get("assignee_id"), "assignee_id") : w.assigneeId(),
                body.has("asset_id") ? WorkItemInput.uuid(body.get("asset_id"), "asset_id") : w.assetId(),
                body.has("due_on") ? WorkItemInput.date(body.get("due_on"), "due_on") : w.dueOn());
    }

    private static void fixed(JsonNode body, String field, UUID current) {
        if (body.has(field) && !Objects.equals(WorkItemInput.uuid(body.get(field), field), current)) {
            throw BoardException.invalid(field, "El origen de una tarea no se cambia.");
        }
    }

    private static WorkItemQueries.Filter filter(List<UUID> spaces, UUID assignedTo, String state, UUID assignee, String priority,
            String origin, String dueBefore, UUID after, int limit) {
        if (limit < 1 || limit > 200) {
            throw BoardException.invalid("limit", "El límite va de 1 a 200.");
        }
        allowed("origin", origin, ORIGINS);
        allowed("state", state, Set.of("todo", "in_progress", "done"));
        allowed("priority", priority, Set.of("low", "medium", "high"));
        LocalDate due = null;
        if (dueBefore != null) {
            try {
                due = LocalDate.parse(dueBefore);
            } catch (DateTimeParseException e) {
                throw BoardException.invalid("due_before", "Indica la fecha con el formato AAAA-MM-DD.");
            }
        }
        return new WorkItemQueries.Filter(spaces, assignedTo, state, assignee, priority, origin, due, after, limit);
    }

    private static void allowed(String field, String value, Set<String> values) {
        if (value != null && !values.contains(value)) {
            throw BoardException.invalid(field, "El filtro no es válido.");
        }
    }

    private static UUID after(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            return Cursor.decode(cursor).id();
        } catch (IllegalArgumentException e) {
            throw BoardException.invalid("cursor", "El cursor no es válido.");
        }
    }
}
