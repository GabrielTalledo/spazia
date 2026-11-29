package pe.edu.pucp.tesis.spazia.operations.internal.incident;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardEndpoint;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardWriteLimit;
import pe.edu.pucp.tesis.spazia.operations.internal.board.WorkItemInput;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.UserNames;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Incidencias reportadas por las personas (FE-20; SPEC-029 R7, R8, R14): cualquiera reporta en un espacio activo, sin adjuntos (solo
 * JSON, otro tipo es 415); quien reporta ve las suyas y el personal, las de sus espacios.
 */
@RestController
@RequestMapping("/api/v1")
class IncidentController extends BoardEndpoint {

    private static final Set<String> CATEGORIES = Set.of("infrastructure", "equipment", "cleanliness", "safety", "other");
    private static final Set<String> STATUSES = Set.of("open", "in_progress", "resolved", "dismissed");

    private final IncidentStore store;
    private final IncidentService service;
    private final UserNames names;
    private final BoardWriteLimit limit;

    IncidentController(IncidentStore store, IncidentService service, UserNames names, BoardWriteLimit limit,
                       SpaceAccessPolicy policy, ProblemFactory problems) {
        super(policy, problems);
        this.store = store;
        this.service = service;
        this.names = names;
        this.limit = limit;
    }

    @PostMapping(path = "/spaces/{space_id}/incidents", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> report(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        Actor actor = actor();
        if (!store.activeSpace(spaceId)) {
            throw BoardException.notFound();
        }
        limit.take(actor.userId());
        WorkItemInput.object(body, Set.of("category", "description"));
        String category = oneOf("category", body.path("category").asString(""), CATEGORIES);
        String description = WorkItemInput.text(body.get("description"), "description", 10, 1000);
        IncidentStore.Incident saved = service.report(spaceId, actor, category, description);
        return ResponseEntity.status(HttpStatus.CREATED).body(view(saved, null, false));
    }

    @GetMapping("/spaces/{space_id}/incidents")
    Map<String, Object> ofSpace(@PathVariable("space_id") UUID spaceId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String category, @RequestParam(required = false) String cursor) {
        require(spaceId, STAFF);
        return page(store.list("space_id", spaceId, filter("status", status, STATUSES), filter("category", category, CATEGORIES),
                after(cursor)), true);
    }

    @GetMapping("/me/incidents")
    Map<String, Object> mine(@RequestParam(required = false) String status, @RequestParam(required = false) String cursor) {
        return page(store.list("reporter_id", actor().userId(), filter("status", status, STATUSES), null, after(cursor)), false);
    }

    @GetMapping("/spaces/{space_id}/incidents/{incident_id}")
    Map<String, Object> get(@PathVariable("space_id") UUID spaceId, @PathVariable("incident_id") UUID id) {
        Actor actor = actor();
        IncidentStore.Incident found = store.find(spaceId, id).orElse(null);
        SpaceAccessPolicy.Decision decision = decide(spaceId, STAFF);
        boolean staff = decision == SpaceAccessPolicy.Decision.ALLOWED;
        if (!staff && (found == null || !found.reporterId().equals(actor.userId()))) {
            // El personal fuera de su ámbito recibe 403 en un espacio visible; para una persona usuaria lo ajeno no existe.
            if (decision == SpaceAccessPolicy.Decision.FORBIDDEN && "operator".equals(actor.role())) {
                throw forbidden();
            }
            throw BoardException.notFound();
        }
        if (found == null) {
            throw BoardException.notFound();
        }
        return view(found, staff ? store.links(List.of(id)).get(id) : null, staff);
    }

    @PatchMapping("/spaces/{space_id}/incidents/{incident_id}")
    Map<String, Object> patch(@PathVariable("space_id") UUID spaceId, @PathVariable("incident_id") UUID id,
            @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        limit.take(actor().userId());
        WorkItemInput.object(body, Set.of("status", "resolution_note"));
        String status = oneOf("status", body.path("status").asString(""), STATUSES);
        JsonNode note = body.get("resolution_note");
        String text = note == null || note.isNull() ? null : WorkItemInput.text(note, "resolution_note", 0, 500);
        IncidentStore.Incident saved = service.move(spaceId, id, status, note != null, text, actor().userId());
        return view(saved, store.links(List.of(id)).get(id), true);
    }

    private Map<String, Object> page(List<IncidentStore.Incident> rows, boolean staff) {
        Map<UUID, IncidentStore.Link> links = staff ? store.links(rows.stream().map(IncidentStore.Incident::id).toList()) : Map.of();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", rows.stream().map(i -> view(i, links.get(i.id()), staff)).toList());
        m.put("next_cursor", rows.size() < IncidentStore.PAGE ? null
                : new Cursor(rows.getLast().createdAt(), rows.getLast().id()).encode());
        return m;
    }

    /** El nombre de quien reportó y la tarea interna solo van al personal. */
    private Map<String, Object> view(IncidentStore.Incident i, IncidentStore.Link link, boolean staff) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("incident_id", i.id());
        m.put("space_id", i.spaceId());
        m.put("category", i.category());
        m.put("description", i.description());
        m.put("status", i.status());
        m.put("created_at", i.createdAt().toString());
        m.put("updated_at", i.updatedAt().toString());
        m.put("resolution_note", i.note());
        m.put("work_item", link == null ? null
                : Map.of("work_item_id", link.workItemId(), "title", link.title(), "status", link.status()));
        if (staff) {
            m.put("reporter", Map.of("display_name",
                    names.displayNames(List.of(i.reporterId())).getOrDefault(i.reporterId(), "Persona dada de baja")));
        }
        return m;
    }

    private static String oneOf(String field, String value, Set<String> values) {
        if (!values.contains(value)) {
            throw BoardException.invalid(field, "El valor no es válido.");
        }
        return value;
    }

    private static String filter(String field, String value, Set<String> values) {
        return value == null ? null : oneOf(field, value, values);
    }

    private static Cursor after(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            return Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            throw BoardException.invalid("cursor", "El cursor no es válido.");
        }
    }
}
