package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Órdenes de la vista instantánea y de la validación del conteo (D-07, DLT-016, SPEC-024 §2.1 B): guarda la fila {@code command} con
 * su clase y vigencia del catálogo y publica {@code command.v1} con QoS 1 por {@link DeviceGateway}. Las vence el barrido común.
 */
@Component
class InstantCommands {

    static final String SNAPSHOT = "capture_snapshot";
    static final String CONFIG_IMAGE = "capture_config_image";
    static final String VALIDATION = "run_validation_capture";

    record Issued(UUID commandId, Instant createdAt, Instant expiresAt, String message) {
    }

    private final JdbcClient jdbc;
    private final DeviceGateway gateway;
    private final JsonMapper json;
    private final Clock clock;

    InstantCommands(JdbcClient jdbc, DeviceGateway gateway, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.json = json;
        this.clock = clock;
    }

    /** Inserta la orden en estado {@code created}; la publicación va aparte para poder suscribirse antes (ADR-0023). */
    Issued create(UUID nodeId, UUID spaceId, String type, JsonNode params, String originKind, UUID originId) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        String commandClass = VALIDATION.equals(type) ? "maintenance" : "interactive";
        Instant expires = now.plus(Duration.ofSeconds("interactive".equals(commandClass) ? 60 : 300));
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO command (command_id, node_id, space_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, 'created', ?, ?, ?, ?)
                """).param(id).param(nodeId).param(spaceId).param(type).param(commandClass).param(json.writeValueAsString(params))
                .param(originKind).param(originId).param(utc(now)).param(utc(expires)).update();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("v", 1);
        m.put("command_id", id.toString());
        m.put("type", type);
        m.put("issued_at", now.toString());
        m.put("expires_at", expires.toString());
        m.put("attempt", 1);
        m.put("params", params);
        return new Issued(id, now, expires, json.writeValueAsString(m));
    }

    /** Publica la orden y la marca {@code sent}; una falla de publicación la deja {@code created} y la propaga. */
    void publish(UUID nodeId, Issued issued) {
        gateway.publishCommand(nodeId, issued.message());
        jdbc.sql("UPDATE command SET state = 'sent', sent_at = ? WHERE command_id = ? AND state = 'created'")
                .param(utc(clock.instant())).param(issued.commandId()).update();
    }

    /** Cierra la orden con su resultado si aún no está en un estado final. */
    void finish(UUID commandId, String state, String code, String detail) {
        jdbc.sql("""
                UPDATE command SET state = ?, finished_at = ?, result_code = ?, result_detail = ?
                WHERE command_id = ? AND state NOT IN ('succeeded', 'failed', 'expired')
                """).param(state).param(utc(clock.instant())).param(code).param(detail).param(commandId).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
