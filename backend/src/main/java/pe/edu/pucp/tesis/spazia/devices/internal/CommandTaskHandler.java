package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Manejador del tipo {@code command} del planificador (SD-09, FE-117, SR-01): emite una orden al nodo (o a todos los del espacio) o, si
 * es un {@code display_message}, crea el mensaje de pantalla programado. Valida al guardar y repite las comprobaciones de la ruta
 * directa al ejecutar (nodo del espacio y no retirado, catálogo y esquema {@code command/1}, tasa, texto de 140 caracteres y
 * auditoría). Es idempotente por {@code taskRunId}. Parámetros: {@code type}, {@code params} y {@code node_id} opcional.
 */
@Component
class CommandTaskHandler implements ScheduledTaskHandler {

    private static final int DEFAULT_TTL_S = 60;
    private static final int MAX_TTL_S = 86_400;
    private static final Set<String> SEVERITIES = Set.of("info", "warning", "critical");
    private static final RateBuckets.Limit PER_TASK = new RateBuckets.Limit("command_task", 10, 10.0 / 60);

    private final CommandService commands;
    private final CommandValidator validator;
    private final DisplayMessageService messages;
    private final DisplayMessageStore messageStore;
    private final NodeStore nodes;
    private final AuditTrail audit;
    private final TransactionTemplate transaction;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    CommandTaskHandler(CommandService commands, CommandValidator validator, DisplayMessageService messages,
                       DisplayMessageStore messageStore, NodeStore nodes, AuditTrail audit, TransactionTemplate transaction,
                       JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.commands = commands;
        this.validator = validator;
        this.messages = messages;
        this.messageStore = messageStore;
        this.nodes = nodes;
        this.audit = audit;
        this.transaction = transaction;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.COMMAND;
    }

    @Override
    public List<FieldIssue> validate(UUID space, Map<String, Object> task) {
        List<FieldIssue> issues = new ArrayList<>();
        if (space == null) {
            issues.add(new FieldIssue("scope", "La tarea de órdenes pertenece a un espacio."));
            return issues;
        }
        Object type = task.get("type");
        Map<?, ?> params = task.get("params") instanceof Map<?, ?> m ? m : null;
        if (!(type instanceof String t) || !CommandRules.known(t)) {
            issues.add(new FieldIssue("params.type", "El tipo de orden no existe en el catálogo."));
            return issues;
        }
        if (params == null) {
            issues.add(new FieldIssue("params.params", "Los parámetros deben ser un objeto."));
            return issues;
        }
        nodeIssue(space, task.get("node_id"), issues);
        if ("display_message".equals(t)) {
            textIssues(params, issues);
        } else {
            for (FieldIssue i : validator.check(json.valueToTree(Map.of("type", t, "params", params)))) {
                issues.add(new FieldIssue("params." + i.field(), i.message()));
            }
        }
        return issues;
    }

    private void nodeIssue(UUID space, Object nodeId, List<FieldIssue> issues) {
        if (nodeId == null) {
            return;
        }
        UUID id;
        try {
            id = UUID.fromString(String.valueOf(nodeId));
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("params.node_id", "El identificador del nodo no es válido."));
            return;
        }
        // Un nodo de otro espacio se trata igual que uno inexistente: no se revela su existencia (API1).
        if (nodes.find(id).filter(n -> space.equals(n.spaceId()) && !"retired".equals(n.status())).isEmpty()) {
            issues.add(new FieldIssue("params.node_id", "El nodo no existe en este espacio o está retirado."));
        }
    }

    private static void textIssues(Map<?, ?> params, List<FieldIssue> issues) {
        String text = params.get("text") instanceof String s ? s.trim() : "";
        if (text.isEmpty() || text.length() > 140) {
            issues.add(new FieldIssue("params.params.text", "El texto debe tener de 1 a 140 caracteres."));
        }
        if (params.get("severity") != null && !SEVERITIES.contains(String.valueOf(params.get("severity")))) {
            issues.add(new FieldIssue("params.params.severity", "La severidad debe ser info, warning o critical."));
        }
        if (params.get("ttl_s") != null && !(params.get("ttl_s") instanceof Number n && n.intValue() >= 1 && n.intValue() <= MAX_TTL_S)) {
            issues.add(new FieldIssue("params.params.ttl_s", "La vigencia debe estar entre 1 y 86400 segundos."));
        }
    }

    @Override
    public void run(TaskContext context) {
        UUID space = context.spaceId().orElseThrow(() -> new IllegalArgumentException("La tarea de órdenes requiere un espacio."));
        List<FieldIssue> issues = validate(space, context.params());
        if (!issues.isEmpty()) {
            throw new IllegalArgumentException("La tarea de órdenes ya no es válida: " + issues.get(0).message());
        }
        String type = (String) context.params().get("type");
        Map<?, ?> params = (Map<?, ?>) context.params().get("params");
        UUID node = context.params().get("node_id") == null ? null : UUID.fromString(String.valueOf(context.params().get("node_id")));
        if ("display_message".equals(type)) {
            displayMessage(context, space, node, params);
            return;
        }
        List<UUID> targets = node != null ? List.of(node) : messageStore.nodesOf(space);
        for (UUID target : targets) {
            boolean done = jdbc.sql("SELECT count(*) FROM command WHERE origin_kind = 'task' AND origin_id = ? AND node_id = ?")
                    .param(context.taskRunId()).param(target).query(Long.class).single() > 0;
            if (!done) {
                takeRate(context, target);
                JsonNode body = json.valueToTree(params);
                CommandStore.Row row = commands.issue(target, space, type, body, "task", context.taskRunId());
                transaction.executeWithoutResult(s -> audit.system("command.issue", "command", row.commandId(), space,
                        auditDetail(context, target, row)));
            }
        }
    }

    private static Map<String, Object> auditDetail(TaskContext context, UUID node, CommandStore.Row row) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("node_id", node.toString());
        d.put("type", row.kind());
        d.put("class", row.commandClass());
        d.put("scheduled_task_id", context.scheduledTaskId().toString());
        return d;
    }

    /** Aplica los mismos límites que la ruta directa (DLT-028); si se agotan, falla y el motor reintenta con espera. */
    private void takeRate(TaskContext context, UUID node) {
        Boolean ok = transaction.execute(s -> {
            RateBuckets buckets = new RateBuckets(jdbc);
            Instant now = clock.instant();
            return buckets.take(PER_TASK, context.scheduledTaskId().toString(), now)
                    && buckets.take(CommandController.PER_NODE, node.toString(), now);
        });
        if (!Boolean.TRUE.equals(ok)) {
            throw new IllegalStateException("Se superó el límite de órdenes por nodo; se reintentará.");
        }
    }

    private void displayMessage(TaskContext context, UUID space, UUID node, Map<?, ?> params) {
        boolean done = jdbc.sql("SELECT count(*) FROM display_message WHERE origin_kind = 'task' AND origin_id = ?")
                .param(context.taskRunId()).query(Long.class).single() > 0;
        if (done) {
            return;
        }
        int ttl = params.get("ttl_s") instanceof Number n ? n.intValue() : DEFAULT_TTL_S;
        Instant now = clock.instant();
        String severity = params.get("severity") == null ? "info" : String.valueOf(params.get("severity"));
        String text = ((String) params.get("text")).trim();
        DisplayMessageStore.Row row = messages.create(space, node, text, severity, null, now, now.plusSeconds(ttl), "task",
                context.taskRunId());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("severity", severity);
        detail.put("node_id", node == null ? null : node.toString());
        detail.put("scheduled_task_id", context.scheduledTaskId().toString());
        transaction.executeWithoutResult(s -> audit.system("display_message.create", "display_message", row.id(), space, detail));
    }
}
