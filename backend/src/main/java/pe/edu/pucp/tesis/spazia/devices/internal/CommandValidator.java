package pe.edu.pucp.tesis.spazia.devices.internal;

import com.networknt.schema.Error;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Validación única de {@code type} y {@code params} de una orden contra el catálogo y el esquema {@code command/1} (FE-61, PV-07):
 * la comparten la ruta directa y las tareas programadas para que ninguna se salte las comprobaciones.
 */
@Component
class CommandValidator {

    private final CommandService commands;
    private final NodeSchemaValidator schemas;
    private final Clock clock;
    private final JsonMapper json;

    CommandValidator(CommandService commands, NodeSchemaValidator schemas, Clock clock, JsonMapper json) {
        this.commands = commands;
        this.schemas = schemas;
        this.clock = clock;
        this.json = json;
    }

    /** Valida el cuerpo {@code {type, params}} armando el mensaje {@code command/1} que viajaría al nodo. */
    List<FieldIssue> check(JsonNode body) {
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
        return checkMessage(type, body.path("params"));
    }

    /**
     * Valida {@code params} de un tipo ya admitido por quien llama contra el esquema {@code command/1}; lo usa también la sesión de
     * mantenimiento (ADR-0025), cuyos diagnósticos la ruta general no admite.
     */
    List<FieldIssue> checkMessage(String type, JsonNode params) {
        List<FieldIssue> issues = new ArrayList<>();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Map<String, Object> message = commands.message(UuidV7.next(now.toEpochMilli()), type, now, now.plusSeconds(60), 1, params);
        for (Error e : schemas.validate("command", json.valueToTree(message))) {
            String path = e.getInstanceLocation().toString().replaceFirst("^/params/?", "").replace('/', '.');
            issues.add(new FieldIssue(path.isEmpty() ? "params" : path, "El valor no cumple el catálogo de órdenes."));
        }
        return issues;
    }
}
