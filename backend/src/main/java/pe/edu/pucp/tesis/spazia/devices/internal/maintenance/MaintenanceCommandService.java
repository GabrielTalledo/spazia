package pe.edu.pucp.tesis.spazia.devices.internal.maintenance;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.api.MaintenanceCommands;
import pe.edu.pucp.tesis.spazia.devices.internal.NodeCommandIssuer;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Implementación de {@link MaintenanceCommands} (SPEC-030 §2.2, ADR-0025, INV-06, INV-07): comprueba la lista cerrada y las claves
 * exactas de los parámetros, añade los campos de la sesión que el nodo valida con su reloj, rechaza la cámara en
 * {@code diag_sensor_read} y los nodos dados de baja o sin conexión, y solo entonces envía por la cola de órdenes vigente.
 */
@Component
class MaintenanceCommandService implements MaintenanceCommands {

    /** Servicio que el núcleo reinicia en una sesión: el agente (DPR-100, A8; la API no admite elegirlo). */
    static final String RESTART_TARGET = "agent";

    private final NodeCommandIssuer issuer;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    MaintenanceCommandService(NodeCommandIssuer issuer, JdbcClient jdbc, JsonMapper json) {
        this.issuer = issuer;
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public UUID send(UUID nodeId, Type type, JsonNode params, UUID sessionId, Instant sessionExpiresAt, UUID actorId) {
        Target target = target(nodeId).orElseThrow(() -> new Rejected(404, null, null, "El nodo no existe."));
        ObjectNode wire = wireParams(type, params, sessionId, sessionExpiresAt);
        if ("retired".equals(target.status())) {
            throw new Rejected(409, "node_retired", null, "El nodo está dado de baja.");
        }
        if (target.offline()) {
            throw new Rejected(409, "node_offline", null, "El nodo está sin conexión; el comando no se envió. Inténtalo cuando vuelva.");
        }
        return issuer.issueInSession(nodeId, target.spaceId(), type.wire(), wire, actorId, sessionId);
    }

    /** Parámetros del mensaje {@code command/1}: los de la API más la sesión; 400 si sobran o faltan claves o no cumplen el esquema. */
    private ObjectNode wireParams(Type type, JsonNode params, UUID sessionId, Instant sessionExpiresAt) {
        JsonNode given = params == null || params.isNull() ? json.createObjectNode() : params;
        if (!given.isObject()) {
            throw new Rejected(400, null, "params", "Los parámetros deben ser un objeto.");
        }
        Set<String> keys = new HashSet<>(given.propertyNames());
        if (!keys.equals(type.paramKeys())) {
            throw new Rejected(400, null, "params", "Los parámetros no corresponden al comando elegido.");
        }
        ObjectNode wire = ((ObjectNode) given).deepCopy();
        if (type == Type.RESTART_SERVICE) {
            wire.put("service", RESTART_TARGET);
        }
        if (type == Type.DIAG_SENSOR_READ && !environmental(given.path("variable").asString(""))) {
            throw new Rejected(400, null, "params.variable", "La variable no es ambiental; la cámara no se consulta en una sesión.");
        }
        wire.put("session_id", sessionId.toString());
        wire.put("session_expires_at", sessionExpiresAt.toString());
        List<FieldIssue> issues = issuer.check(type.wire(), wire);
        if (!issues.isEmpty()) {
            FieldIssue first = issues.get(0);
            throw new Rejected(400, null, first.field(), "Los parámetros no cumplen la lista cerrada de comandos.");
        }
        return wire;
    }

    /** Variable medida por un sensor del catálogo (INV-07: {@code occupancy} viene de la cámara y queda fuera). */
    private boolean environmental(String code) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM variable_catalog WHERE code = ? AND source = 'sensor')").param(code)
                .query(Boolean.class).single();
    }

    @Override
    public List<CommandView> list(UUID sessionId) {
        return issuer.sessionCommands(sessionId).stream().map(c -> new CommandView(c.commandId(), c.type(), c.state(), c.createdAt(),
                "succeeded".equals(c.state()) || "failed".equals(c.state()) ? c.finishedAt() : null, c.result(), c.code())).toList();
    }

    @Override
    public Optional<Target> target(UUID nodeId) {
        return jdbc.sql("""
                SELECT n.node_id, n.display_name, n.status, n.link_state, a.space_id, s.name
                FROM node n
                LEFT JOIN node_assignment a ON a.node_id = n.node_id AND a.valid @> now()
                LEFT JOIN space s ON s.space_id = a.space_id
                WHERE n.node_id = ?
                """).param(nodeId).query((rs, i) -> new Target(rs.getObject(1, UUID.class),
                        rs.getString(2) == null ? "Nodo sin nombre" : rs.getString(2), rs.getString(3),
                        "offline".equals(rs.getString(4)), rs.getObject(5, UUID.class), rs.getString(6))).optional();
    }
}
