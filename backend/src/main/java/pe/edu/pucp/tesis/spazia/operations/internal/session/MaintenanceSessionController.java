package pe.edu.pucp.tesis.spazia.operations.internal.session;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.api.MaintenanceCommands;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardEndpoint;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardException;
import pe.edu.pucp.tesis.spazia.operations.internal.board.BoardWriteLimit;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.UserNames;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Rutas de la sesión de mantenimiento (FE-62, SPEC-030 §2.2, ADR-0025): solo el administrador, en toda la plataforma. Valida la
 * forma de la petición (lista cerrada, claves exactas) antes de tocar la sesión, así un comando inválido no consume cupo ni se envía.
 */
@RestController
@RequestMapping("/api/v1")
class MaintenanceSessionController extends BoardEndpoint {

    private static final int PAGE = 20;

    private final MaintenanceSessionService service;
    private final MaintenanceSessionStore store;
    private final MaintenanceCommands commands;
    private final BoardWriteLimit limit;
    private final UserNames names;

    MaintenanceSessionController(MaintenanceSessionService service, MaintenanceSessionStore store, MaintenanceCommands commands,
                                 BoardWriteLimit limit, UserNames names, SpaceAccessPolicy policy, ProblemFactory problems) {
        super(policy, problems);
        this.service = service;
        this.store = store;
        this.commands = commands;
        this.limit = limit;
        this.names = names;
    }

    @PostMapping("/nodes/{node_id}/maintenance-sessions")
    ResponseEntity<Map<String, Object>> open(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body) {
        Actor admin = admin();
        limit.take(admin.userId());
        if (body == null || !body.isObject() || !Set.copyOf(body.propertyNames()).equals(Set.of("reason"))
                || !body.path("reason").isString()) {
            throw BoardException.invalid("reason", "Indica el motivo de la sesión.");
        }
        String reason = body.path("reason").asString().strip();
        if (reason.length() < 10 || reason.length() > 200) {
            throw BoardException.invalid("reason", "El motivo debe tener entre 10 y 200 caracteres.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(view(service.open(admin.userId(), nodeId, reason)));
    }

    @GetMapping("/nodes/{node_id}/maintenance-sessions")
    Map<String, Object> list(@PathVariable("node_id") UUID nodeId, @RequestParam(name = "cursor", required = false) String cursor) {
        admin();
        commands.target(nodeId).orElseThrow(BoardException::notFound);
        Cursor before;
        try {
            before = cursor == null ? null : Cursor.decode(cursor);
        } catch (RuntimeException e) {
            throw BoardException.invalid("cursor", "El cursor no es válido.");
        }
        service.expireDueFor(nodeId);
        List<MaintenanceSessionStore.Row> rows = store.listByNode(nodeId, before, PAGE + 1);
        List<Map<String, Object>> items = new ArrayList<>();
        rows.stream().limit(PAGE).forEach(r -> items.add(view(r)));
        String next = null;
        if (rows.size() > PAGE) {
            MaintenanceSessionStore.Row last = rows.get(PAGE - 1);
            next = new Cursor(last.openedAt(), last.sessionId()).encode();
        }
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("items", items);
        page.put("next_cursor", next);
        return page;
    }

    @GetMapping("/maintenance-sessions/{session_id}")
    Map<String, Object> get(@PathVariable("session_id") UUID sessionId) {
        admin();
        return view(service.current(sessionId));
    }

    @PostMapping("/maintenance-sessions/{session_id}/close")
    Map<String, Object> close(@PathVariable("session_id") UUID sessionId) {
        Actor admin = admin();
        limit.take(admin.userId());
        return view(service.close(admin.userId(), sessionId));
    }

    @PostMapping("/maintenance-sessions/{session_id}/commands")
    ResponseEntity<Map<String, Object>> run(@PathVariable("session_id") UUID sessionId, @RequestBody JsonNode body) {
        Actor admin = admin();
        limit.take(admin.userId());
        if (body == null || !body.isObject() || !body.path("type").isString()
                || !Set.of("type", "params").containsAll(Set.copyOf(body.propertyNames()))) {
            throw BoardException.invalid("type", "Elige un comando de la lista de mantenimiento.");
        }
        MaintenanceCommands.Type type = MaintenanceCommands.Type.of(body.path("type").asString())
                .orElseThrow(() -> BoardException.invalid("type", "El comando no está en la lista de mantenimiento."));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(command(service.run(admin.userId(), sessionId, type, body.get("params"))));
    }

    @GetMapping("/maintenance-sessions/{session_id}/commands")
    List<Map<String, Object>> commands(@PathVariable("session_id") UUID sessionId) {
        admin();
        return service.commands(sessionId).stream().map(MaintenanceSessionController::command).toList();
    }

    private static Actor admin() {
        Actor actor = actor();
        if (!"admin".equals(actor.role())) {
            throw forbidden();
        }
        return actor;
    }

    private Map<String, Object> view(MaintenanceSessionStore.Row r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("session_id", r.sessionId());
        String nodeName = commands.target(r.nodeId()).map(MaintenanceCommands.Target::name).orElse("Nodo sin nombre");
        v.put("node", Map.of("node_id", r.nodeId(), "name", nodeName));
        v.put("space", Map.of("space_id", r.spaceId(), "name", r.spaceName()));
        v.put("reason", r.reason());
        v.put("state", r.state());
        String who = names.displayNames(List.of(r.openedBy())).getOrDefault(r.openedBy(), "Administrador");
        v.put("opened_by", Map.of("display_name", who));
        v.put("opened_at", r.openedAt());
        v.put("expires_at", r.expiresAt());
        v.put("closed_at", r.closedAt());
        v.put("commands_used", r.commandsUsed());
        v.put("commands_max", MaintenanceSessionStore.MAX_COMMANDS);
        return v;
    }

    private static Map<String, Object> command(MaintenanceCommands.CommandView c) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("command_id", c.commandId());
        v.put("type", c.type());
        v.put("state", c.state());
        v.put("created_at", c.createdAt());
        v.put("acked_at", c.ackedAt());
        v.put("result", c.result());
        v.put("code", c.code());
        return v;
    }
}
