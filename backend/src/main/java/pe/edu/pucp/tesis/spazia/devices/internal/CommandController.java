package pe.edu.pucp.tesis.spazia.devices.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.networknt.schema.Error;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeAccess.Caller;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Órdenes a nodos (R25, DLT-016, DLT-028, DLT-036): {@code sendCommand}, {@code sendSpaceNodeCommand}, {@code listCommands} y
 * {@code getCommand}. Valida {@code type} y {@code params} contra {@code command/1}; límites de 10 por minuto por persona y 30 por
 * nodo con 429 y {@code Retry-After}. Las lecturas globales del {@code operator} se acotan a los nodos de sus espacios.
 */
@RestController
class CommandController {

    private static final int DEFAULT_LIMIT = 50;
    private static final RateBuckets.Limit PER_USER = new RateBuckets.Limit("command_user", 10, 10.0 / 60);
    private static final RateBuckets.Limit PER_NODE = new RateBuckets.Limit("command_node", 30, 30.0 / 60);

    private final CommandService commands;
    private final NodeSchemaValidator validator;
    private final NodeStore nodes;
    private final NodeAccess access;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final JsonMapper json;
    private final AuditTrail audit;

    CommandController(CommandService commands, NodeSchemaValidator validator, NodeStore nodes, NodeAccess access,
                      ProblemFactory problems, JdbcClient jdbc, TransactionTemplate transaction, Clock clock, JsonMapper json, AuditTrail audit) {
        this.commands = commands;
        this.validator = validator;
        this.nodes = nodes;
        this.access = access;
        this.problems = problems;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
        this.json = json;
        this.audit = audit;
    }

    @PostMapping("/api/v1/nodes/{node_id}/commands")
    ResponseEntity<?> send(@PathVariable("node_id") UUID nodeId, @RequestBody JsonNode body, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<NodeStore.Row> node = nodes.find(nodeId);
        return node.isEmpty() ? problems.response(request, 404, null) : issue(node.get(), caller, body, request);
    }

    @PostMapping("/api/v1/spaces/{space_id}/nodes/{node_id}/commands")
    ResponseEntity<?> sendInSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("node_id") UUID nodeId,
                                  @RequestBody JsonNode body, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isEmpty()) {
            denied = access.checkSpace(spaceId, NodeAccess.STAFF, request);
        }
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<NodeStore.Row> node = nodes.find(nodeId).filter(n -> spaceId.equals(n.spaceId()));
        return node.isEmpty() ? problems.response(request, 404, null) : issue(node.get(), caller, body, request);
    }

    @GetMapping("/api/v1/nodes/{node_id}/commands")
    ResponseEntity<?> list(@PathVariable("node_id") UUID nodeId, @RequestParam(name = "state", required = false) String state,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) Integer limit, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (nodes.find(nodeId).filter(n -> access.visible(caller, n)).isEmpty()) {
            return problems.response(request, 404, null);
        }
        int size = limit == null ? DEFAULT_LIMIT : limit;
        if (size < 1 || size > 100 || (state != null && !CommandStore.NEXT.containsKey(state) && !CommandStore.FINAL.contains(state))) {
            return problems.response(request, 400, List.of(new FieldIssue(size < 1 || size > 100 ? "limit" : "state",
                    "El valor no es válido.")));
        }
        Cursor before;
        try {
            before = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            return problems.response(request, 400, List.of(new FieldIssue("cursor", "El cursor no es válido.")));
        }
        List<CommandStore.Row> rows = commands.list(nodeId, state, before, size + 1);
        boolean more = rows.size() > size;
        List<CommandStore.Row> page = more ? rows.subList(0, size) : rows;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page.stream().map(CommandController::view).toList());
        out.put("next_cursor", more ? new Cursor(page.get(size - 1).createdAt(), page.get(size - 1).commandId()).encode() : null);
        return ResponseEntity.ok(out);
    }

    @GetMapping("/api/v1/nodes/{node_id}/commands/{command_id}")
    ResponseEntity<?> get(@PathVariable("node_id") UUID nodeId, @PathVariable("command_id") UUID commandId, HttpServletRequest request) {
        Caller caller = access.caller();
        Optional<ResponseEntity<?>> denied = access.requireRole(caller, NodeAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (nodes.find(nodeId).filter(n -> access.visible(caller, n)).isEmpty()) {
            return problems.response(request, 404, null);
        }
        return commands.find(commandId).filter(c -> c.nodeId().equals(nodeId))
                .<ResponseEntity<?>>map(c -> ResponseEntity.ok(view(c))).orElseGet(() -> problems.response(request, 404, null));
    }

    private ResponseEntity<?> issue(NodeStore.Row node, Caller caller, JsonNode body, HttpServletRequest request) {
        List<FieldIssue> issues = check(body);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        if ("retired".equals(node.status())) {
            return problems.response(request, 409, null);
        }
        Optional<Integer> wait = rateLimited(caller, node.nodeId());
        if (wait.isPresent()) {
            return ResponseEntity.status(429).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .header("Retry-After", Integer.toString(wait.get())).body(problems.build(request, 429, null));
        }
        CommandStore.Row row = commands.issue(node.nodeId(), node.spaceId(), body.path("type").asString(), body.path("params"), caller.userId());
        // Registro inalterable de la acción IoT (FE-61, DLT-019): quién, qué orden y a qué nodo.
        transaction.executeWithoutResult(s -> audit.user("command.issue", "command", row.commandId(), node.spaceId(), caller.userId(),
                Map.of("node_id", node.nodeId().toString(), "type", row.kind(), "class", row.commandClass())));
        return ResponseEntity.accepted().body(view(row));
    }

    /** Valida {@code type} y {@code params} armando el mensaje {@code command/1} que viajaría al nodo. */
    private List<FieldIssue> check(JsonNode body) {
        List<FieldIssue> issues = new ArrayList<>();
        String type = body.isObject() ? body.path("type").asString("") : "";
        if (!CommandRules.known(type)) {
            issues.add(new FieldIssue("type", "El tipo de orden no existe en el catálogo."));
            return issues;
        }
        if (!body.path("params").isObject()) {
            issues.add(new FieldIssue("params", "Los parámetros deben ser un objeto."));
            return issues;
        }
        java.time.Instant now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Map<String, Object> message = commands.message(UuidV7.next(now.toEpochMilli()), type, now, now.plusSeconds(60), 1, body.path("params"));
        for (Error e : validator.validate("command", json.valueToTree(message))) {
            String path = e.getInstanceLocation().toString().replaceFirst("^/params/?", "").replace('/', '.');
            issues.add(new FieldIssue(path.isEmpty() ? "params" : path, "El valor no cumple el catálogo de órdenes."));
        }
        return issues;
    }

    /** Segundos de espera si se agotó el límite por persona o por nodo (DLT-028); vacío si la orden puede emitirse. */
    private Optional<Integer> rateLimited(Caller caller, UUID nodeId) {
        return transaction.execute(s -> {
            RateBuckets buckets = new RateBuckets(jdbc);
            java.time.Instant now = clock.instant();
            if (!buckets.take(PER_USER, String.valueOf(caller.userId()), now)) {
                return Optional.of(6);
            }
            return buckets.take(PER_NODE, nodeId.toString(), now) ? Optional.<Integer>empty() : Optional.of(2);
        });
    }

    static Map<String, Object> view(CommandStore.Row c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("command_id", c.commandId());
        m.put("node_id", c.nodeId());
        m.put("type", c.kind());
        m.put("class", c.commandClass());
        m.put("params", c.params());
        m.put("state", c.state());
        m.put("attempts", c.attempts());
        m.put("created_at", c.createdAt().toString());
        m.put("expires_at", c.expiresAt().toString());
        m.put("finished_at", c.finishedAt() == null ? null : c.finishedAt().toString());
        m.put("result_code", c.resultCode());
        m.put("result_detail", c.resultDetail());
        return m;
    }
}
