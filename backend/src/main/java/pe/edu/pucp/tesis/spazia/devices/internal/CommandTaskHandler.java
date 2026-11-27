package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Manejador del tipo {@code command} del planificador (SD-09, FE-117): emite una orden al nodo (o a todos los del espacio) o, si es un
 * {@code display_message}, crea el mensaje de pantalla programado. Es idempotente por {@code taskRunId}: un reintento de la misma ventana
 * no repite la orden. Parámetros: {@code type}, {@code params} y {@code node_id} opcional.
 */
@Component
class CommandTaskHandler implements ScheduledTaskHandler {

    private static final int DEFAULT_TTL_S = 60;

    private final CommandService commands;
    private final DisplayMessageService messages;
    private final DisplayMessageStore messageStore;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    CommandTaskHandler(CommandService commands, DisplayMessageService messages, DisplayMessageStore messageStore, JdbcClient jdbc,
                       JsonMapper json, Clock clock) {
        this.commands = commands;
        this.messages = messages;
        this.messageStore = messageStore;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public TaskType type() {
        return TaskType.COMMAND;
    }

    @Override
    public void run(TaskContext context) {
        UUID space = context.spaceId().orElseThrow(() -> new IllegalArgumentException("La tarea de órdenes requiere un espacio."));
        String type = String.valueOf(context.params().get("type"));
        Map<?, ?> params = context.params().get("params") instanceof Map<?, ?> m ? m : Map.of();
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
                commands.issue(target, space, type, json.valueToTree(params), "task", context.taskRunId());
            }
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
        messages.create(space, node, String.valueOf(params.get("text")), severity, now, now.plusSeconds(ttl), "task", context.taskRunId());
    }
}
