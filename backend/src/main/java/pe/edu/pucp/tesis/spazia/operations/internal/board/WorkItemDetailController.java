package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.UserNames;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/** Comentarios, historial y lista de verificación de una tarea (FE-15, FE-19; SPEC-029 R3, R4, R10, R11). */
@RestController
@RequestMapping("/api/v1/spaces/{space_id}/work-items/{work_item_id}")
class WorkItemDetailController extends BoardEndpoint {

    private record Entry(UUID id, UUID person, String text, String from, String to, Instant at) {
    }

    private final WorkItemStore items;
    private final ChecklistStore checks;
    private final ChecklistService checklist;
    private final BoardWriteLimit limit;
    private final JdbcClient jdbc;
    private final UserNames names;
    private final Clock clock;

    WorkItemDetailController(WorkItemStore items, ChecklistStore checks, ChecklistService checklist, JdbcClient jdbc, UserNames names,
                             Clock clock, BoardWriteLimit limit, SpaceAccessPolicy policy,
                             ProblemFactory problems) {
        super(policy, problems);
        this.items = items;
        this.checks = checks;
        this.checklist = checklist;
        this.limit = limit;
        this.jdbc = jdbc;
        this.names = names;
        this.clock = clock;
    }

    @GetMapping("/comments")
    Map<String, Object> comments(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "50") int limit) {
        item(spaceId, id);
        List<Entry> rows = page("SELECT comment_id, author_id, body, NULL, NULL, created_at FROM work_item_comment", "comment_id",
                id, cursor, limit);
        Map<UUID, String> people = people(rows);
        return envelope(rows, limit, rows.stream().map(e -> comment(e, people)).toList());
    }

    /** Un comentario no se edita ni se borra (R4). */
    @PostMapping("/comments")
    ResponseEntity<Map<String, Object>> addComment(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @RequestBody JsonNode body) {
        item(spaceId, id);
        limit.take(actor().userId());
        WorkItemInput.object(body, Set.of("body"));
        String text = WorkItemInput.text(body.get("body"), "body", 1, 1000);
        UUID author = actor().userId();
        Entry entry = new Entry(UUID.randomUUID(), author, text, null, null, clock.instant());
        jdbc.sql("INSERT INTO work_item_comment (comment_id, work_item_id, author_id, body, created_at) VALUES (?, ?, ?, ?, ?)")
                .params(entry.id(), id, author, text, entry.at().atOffset(ZoneOffset.UTC)).update();
        return ResponseEntity.status(HttpStatus.CREATED).body(comment(entry, names.displayNames(List.of(author))));
    }

    @GetMapping("/events")
    Map<String, Object> events(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "50") int limit) {
        item(spaceId, id);
        List<Entry> rows = page("SELECT event_id, actor_id, kind, from_value, to_value, created_at FROM work_item_event", "event_id",
                id, cursor, limit);
        Map<UUID, String> people = people(rows);
        return envelope(rows, limit, rows.stream().map(e -> event(e, people)).toList());
    }

    @GetMapping("/checks")
    List<Map<String, Object>> checks(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id) {
        item(spaceId, id);
        List<ChecklistStore.Check> rows = checks.list(id);
        Map<UUID, String> people = names.displayNames(rows.stream().map(ChecklistStore.Check::doneBy).filter(Objects::nonNull).toList());
        return rows.stream().map(c -> check(c, people)).toList();
    }

    @PostMapping("/checks")
    ResponseEntity<Map<String, Object>> addCheck(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        limit.take(actor().userId());
        WorkItemInput.object(body, Set.of("label"));
        ChecklistStore.Check added = checklist.add(spaceId, id, WorkItemInput.text(body.get("label"), "label", 1, 120));
        return ResponseEntity.status(HttpStatus.CREATED).body(check(added, Map.of()));
    }

    @PatchMapping("/checks/{check_id}")
    Map<String, Object> changeCheck(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @PathVariable("check_id") UUID checkId, @RequestBody JsonNode body) {
        require(spaceId, STAFF);
        limit.take(actor().userId());
        WorkItemInput.object(body, Set.of("label", "done"));
        if (body.isEmpty() || (body.has("done") && !body.get("done").isBoolean())) {
            throw BoardException.invalid("done", "Indica el nuevo texto o si está hecho.");
        }
        ChecklistStore.Check saved = checklist.change(spaceId, id, checkId,
                body.has("label") ? WorkItemInput.text(body.get("label"), "label", 1, 120) : null,
                body.has("done") ? body.get("done").asBoolean() : null, actor().userId());
        return check(saved, saved.doneBy() == null ? Map.of() : names.displayNames(List.of(saved.doneBy())));
    }

    @DeleteMapping("/checks/{check_id}")
    ResponseEntity<Void> deleteCheck(@PathVariable("space_id") UUID spaceId, @PathVariable("work_item_id") UUID id,
            @PathVariable("check_id") UUID checkId) {
        require(spaceId, STAFF);
        limit.take(actor().userId());
        checklist.delete(spaceId, id, checkId);
        return ResponseEntity.noContent().build();
    }

    private void item(UUID spaceId, UUID id) {
        require(spaceId, STAFF);
        items.find(spaceId, id).orElseThrow(BoardException::notFound);
    }

    /** Página cronológica por {@code (created_at, id)}; la tarea ya se comprobó contra su espacio. */
    private List<Entry> page(String select, String idColumn, UUID workItemId, String cursor, int limit) {
        if (limit < 1 || limit > 100) {
            throw BoardException.invalid("limit", "El límite va de 1 a 100.");
        }
        Cursor after;
        try {
            after = cursor == null ? new Cursor(Instant.EPOCH, new UUID(0, 0)) : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            throw BoardException.invalid("cursor", "El cursor no es válido.");
        }
        return jdbc.sql(select + " WHERE work_item_id = ? AND (created_at, " + idColumn + ") > (?, ?) ORDER BY created_at, "
                + idColumn + " LIMIT ?").params(workItemId, after.ts().atOffset(ZoneOffset.UTC), after.id(), limit)
                .query(WorkItemDetailController::entry).list();
    }

    private static Entry entry(ResultSet rs, int n) throws SQLException {
        return new Entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getString(5),
                WorkItemRow.instant(rs, "created_at"));
    }

    private Map<UUID, String> people(List<Entry> rows) {
        return names.displayNames(rows.stream().map(Entry::person).filter(Objects::nonNull).toList());
    }

    private static Map<String, Object> envelope(List<Entry> rows, int limit, List<?> items) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", items);
        m.put("next_cursor", rows.size() < limit ? null : new Cursor(rows.getLast().at(), rows.getLast().id()).encode());
        return m;
    }

    private static Map<String, Object> comment(Entry e, Map<UUID, String> people) {
        return Map.of("comment_id", e.id(), "author", WorkItemQueries.person(e.person(), people), "body", e.text(),
                "created_at", e.at().toString());
    }

    private static Map<String, Object> event(Entry e, Map<UUID, String> people) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event_id", e.id());
        m.put("kind", e.text());
        m.put("actor", WorkItemQueries.person(e.person(), people));
        m.put("from", e.from());
        m.put("to", e.to());
        m.put("created_at", e.at().toString());
        return m;
    }

    private static Map<String, Object> check(ChecklistStore.Check c, Map<UUID, String> people) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("check_id", c.id());
        m.put("label", c.label());
        m.put("done", c.done());
        m.put("done_by", WorkItemQueries.person(c.doneBy(), people));
        m.put("done_at", c.doneAt() == null ? null : c.doneAt().toString());
        m.put("position", c.position());
        return m;
    }
}
