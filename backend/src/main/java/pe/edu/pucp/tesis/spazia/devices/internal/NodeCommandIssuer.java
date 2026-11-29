package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Entrada de los subpaquetes del módulo (modos, FE-59) al envío de órdenes del catálogo (D-07, DLT-016): guarda, publica y
 * reintenta como {@link CommandService}, sin abrir su API al resto del módulo.
 */
@Component
public class NodeCommandIssuer {

    private final CommandService commands;

    NodeCommandIssuer(CommandService commands) {
        this.commands = commands;
    }

    /** Emite la orden y devuelve su identificador; {@code originKind} es {@code user}, {@code task} o {@code system}. */
    public UUID issue(UUID nodeId, UUID spaceId, String type, JsonNode params, String originKind, UUID origin) {
        return commands.issue(nodeId, spaceId, type, params, originKind, origin).commandId();
    }
}
