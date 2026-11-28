package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.devices.ValidationCommands;
import tools.jackson.databind.json.JsonMapper;

/**
 * Orden {@code run_validation_capture} de una sesión de validación (FE-69, DLT-016, SPEC-024 R11): clase de mantenimiento con 300 s de
 * vigencia y origen {@code task} ligado a la sesión. El nodo responde solo con conteos por zona; si la publicación falla, la orden
 * queda {@code created} y la reintenta el barrido común de órdenes.
 */
@Component
class ValidationCaptureSender implements ValidationCommands {

    private static final Logger LOG = LoggerFactory.getLogger(ValidationCaptureSender.class);

    private final JdbcClient jdbc;
    private final InstantCommands commands;
    private final JsonMapper json;

    ValidationCaptureSender(JdbcClient jdbc, InstantCommands commands, JsonMapper json) {
        this.jdbc = jdbc;
        this.commands = commands;
        this.json = json;
    }

    @Override
    @Transactional
    public UUID sendValidationCapture(UUID nodeId, UUID sessionId, int durationS, int everyS) {
        UUID spaceId = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> now()")
                .param(nodeId).query(UUID.class).optional().orElse(null);
        var params = json.createObjectNode().put("session_id", sessionId.toString()).put("duration_s", durationS).put("every_s", everyS);
        InstantCommands.Issued issued = commands.create(nodeId, spaceId, InstantCommands.VALIDATION, params, "task", sessionId);
        try {
            commands.publish(nodeId, issued);
        } catch (RuntimeException e) {
            LOG.warn("No se pudo publicar la captura de validación {}: {}", issued.commandId(), e.toString());
        }
        return issued.commandId();
    }
}
