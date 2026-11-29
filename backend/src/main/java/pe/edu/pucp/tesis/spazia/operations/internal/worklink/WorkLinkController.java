package pe.edu.pucp.tesis.spazia.operations.internal.worklink;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems;
import pe.edu.pucp.tesis.spazia.operations.api.WorkItems.NewWorkItem;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardEndpoint;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardWriteLimit;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemInput;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemQueries;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemRow;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemService;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tarea desde una alerta o una incidencia, enlazada en ambos sentidos (FE-21, SPEC-029 R5 y R6). El enlace de la alerta lo sirve
 * {@code operations} porque {@code alerting} no conoce las tareas. Un origen de otro espacio no existe (404).
 */
@RestController
@RequestMapping("/api/v1/spaces/{space_id}")
class WorkLinkController extends BoardEndpoint {

    private static final Set<String> FIELDS = Set.of("title", "description", "priority", "assignee_id", "due_on", "asset_id", "checks");
    private static final Map<String, String> CATEGORIES = Map.of("infrastructure", "Infraestructura", "equipment", "Equipamiento",
            "cleanliness", "Limpieza", "safety", "Seguridad", "other", "Otro");

    private record Source(String title, String description) {
    }

    private record Incident(String category, String description, String status) {
    }

    private final WorkItemService service;
    private final WorkItemQueries queries;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final BoardWriteLimit limit;

    WorkLinkController(WorkItemService service, WorkItemQueries queries, JdbcClient jdbc, JsonMapper json, BoardWriteLimit limit,
                       SpaceAccessPolicy policy, ProblemFactory problems) {
        super(policy, problems);
        this.service = service;
        this.queries = queries;
        this.jdbc = jdbc;
        this.json = json;
        this.limit = limit;
    }

    @GetMapping("/alerts/{alert_id}/work-items")
    List<Map<String, Object>> ofAlert(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_id") UUID alertId) {
        require(spaceId, STAFF);
        queries.alertTitle(spaceId, alertId).orElseThrow(BoardException::notFound);
        return jdbc.sql("""
                SELECT work_item_id, title, status FROM work_item WHERE space_id = ? AND alert_id = ? ORDER BY created_at DESC
                """).params(spaceId, alertId).query((rs, n) -> Map.<String, Object>of("work_item_id",
                        rs.getObject("work_item_id", UUID.class), "title", rs.getString("title"), "status", rs.getString("status")))
                .list();
    }

    @PostMapping("/alerts/{alert_id}/work-items")
    ResponseEntity<Map<String, Object>> fromAlert(@PathVariable("space_id") UUID spaceId, @PathVariable("alert_id") UUID alertId,
            @RequestBody(required = false) String body) {
        require(spaceId, STAFF);
        limit.take(actor().userId());
        String title = queries.alertTitle(spaceId, alertId).orElseThrow(BoardException::notFound);
        return create(spaceId, alertId, null, new Source(title, ""), body);
    }

    @PostMapping("/incidents/{incident_id}/work-items")
    ResponseEntity<Map<String, Object>> fromIncident(@PathVariable("space_id") UUID spaceId,
            @PathVariable("incident_id") UUID incidentId, @RequestBody(required = false) String body) {
        require(spaceId, STAFF);
        limit.take(actor().userId());
        Incident incident = jdbc.sql("SELECT category, description, status FROM incident WHERE space_id = ? AND incident_id = ?")
                .params(spaceId, incidentId)
                .query((rs, n) -> new Incident(rs.getString(1), rs.getString(2), rs.getString(3))).optional()
                .orElseThrow(BoardException::notFound);
        if (Set.of("resolved", "dismissed").contains(incident.status())) {
            throw BoardException.conflict("incident_closed", "La incidencia ya está cerrada.");
        }
        Source source = new Source("Incidencia: " + CATEGORIES.get(incident.category()), incident.description());
        return create(spaceId, null, incidentId, source, body);
    }

    private ResponseEntity<Map<String, Object>> create(UUID spaceId, UUID alertId, UUID incidentId, Source source, String raw) {
        JsonNode body = parse(raw);
        WorkItemInput.object(body, FIELDS);
        String priority = body.has("priority") ? WorkItemInput.priority(body.get("priority")) : "medium";
        NewWorkItem request = new NewWorkItem(spaceId,
                body.has("title") ? WorkItemInput.text(body.get("title"), "title", 1, 120) : source.title(),
                body.has("description") ? WorkItemInput.text(body.get("description"), "description", 0, 2000) : source.description(),
                WorkItems.Priority.valueOf(priority.toUpperCase(Locale.ROOT)), WorkItemInput.date(body.get("due_on"), "due_on"),
                WorkItemInput.uuid(body.get("assignee_id"), "assignee_id"), alertId, incidentId,
                WorkItemInput.uuid(body.get("asset_id"), "asset_id"), WorkItemInput.checks(body.get("checks"), "checks"));
        try {
            WorkItemRow row = service.create(request, actor().userId());
            return ResponseEntity.created(WorkItemService.location(spaceId, row.id())).body(row.view());
        } catch (BoardException e) {
            // Dos altas simultáneas: la que pierde en el índice único ya revirtió; aquí se puede leer la ganadora.
            if ("work_item_already_open".equals(e.code()) && e.existingWorkItemId() == null) {
                UUID existing = openFor(spaceId, alertId, incidentId);
                throw BoardException.alreadyOpen(WorkItemService.location(spaceId, existing), existing);
            }
            throw e;
        }
    }

    private UUID openFor(UUID spaceId, UUID alertId, UUID incidentId) {
        return jdbc.sql("SELECT work_item_id FROM work_item WHERE space_id = ? AND status <> 'done' AND "
                + (alertId != null ? "alert_id" : "incident_id") + " = ?")
                .params(spaceId, alertId != null ? alertId : incidentId).query(UUID.class).single();
    }

    /** El cuerpo es opcional: sin él se usan los datos del origen. */
    private JsonNode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return json.createObjectNode();
        }
        try {
            return json.readTree(raw);
        } catch (tools.jackson.core.JacksonException e) {
            throw BoardException.invalid("body", "El cuerpo no es un JSON válido.");
        }
    }
}
