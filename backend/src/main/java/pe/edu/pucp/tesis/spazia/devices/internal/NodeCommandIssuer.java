package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Entrada de los subpaquetes del módulo (modos, FE-59; sesión de mantenimiento, ADR-0025) al envío de órdenes del catálogo (D-07,
 * DLT-016): guarda, publica y reintenta como {@link CommandService}, sin abrir su API al resto del módulo.
 */
@Component
public class NodeCommandIssuer {

    private final CommandService commands;
    private final CommandValidator validator;
    private final CommandStore store;

    NodeCommandIssuer(CommandService commands, CommandValidator validator, CommandStore store) {
        this.commands = commands;
        this.validator = validator;
        this.store = store;
    }

    /** Errores de {@code params} contra el esquema {@code command/1} (vacío si es válido); no comprueba la ruta que lo admite. */
    public List<FieldIssue> check(String type, JsonNode params) {
        return validator.checkMessage(type, params);
    }

    /** Emite la orden ligada a una sesión de mantenimiento (ADR-0025) con origen {@code user}. */
    public UUID issueInSession(UUID nodeId, UUID spaceId, String type, JsonNode params, UUID actorId, UUID sessionId) {
        return commands.issue(nodeId, spaceId, type, params, "user", actorId, sessionId).commandId();
    }

    /** Orden de una sesión con su resultado. */
    public record SessionCommand(UUID commandId, String type, String state, Instant createdAt, Instant finishedAt, String code,
                                 JsonNode result) {
    }

    /** Órdenes de la sesión por creación ascendente. */
    public List<SessionCommand> sessionCommands(UUID sessionId) {
        return store.listBySession(sessionId).stream().map(c -> new SessionCommand(c.commandId(), c.kind(), c.state(), c.createdAt(),
                c.finishedAt(), c.resultCode(), c.result())).toList();
    }

    /** Emite la orden y devuelve su identificador; {@code originKind} es {@code user}, {@code task} o {@code system}. */
    public UUID issue(UUID nodeId, UUID spaceId, String type, JsonNode params, String originKind, UUID origin) {
        return commands.issue(nodeId, spaceId, type, params, originKind, origin).commandId();
    }
}
