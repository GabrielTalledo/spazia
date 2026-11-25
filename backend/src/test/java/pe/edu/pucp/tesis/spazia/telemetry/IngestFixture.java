package pe.edu.pucp.tesis.spazia.telemetry;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Datos mínimos de las pruebas de ingesta: espacio con variables, zona, nodo asignado y mensajes ya resueltos (INV-06). */
public final class IngestFixture {

    private static final AtomicLong SEQ = new AtomicLong(System.nanoTime() & 0xffffffffL);

    private final JdbcClient jdbc;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public IngestFixture(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID space(int... variableIds) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 20, '{}'::jsonb, '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        for (int v : variableIds) {
            jdbc.sql("INSERT INTO space_variable (space_id, variable_id, enabled) VALUES (?, ?, true)").param(id).param((short) v).update();
        }
        return id;
    }

    public UUID zone(UUID space) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'Z', 1, '[]'::jsonb, true)")
                .param(id).param(space).update();
        return id;
    }

    /** Nodo activo asignado al espacio desde hace dos días. */
    public UUID node(UUID space) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version)
                VALUES (:id, :id::text, 'rpi5', true, true, 'active', '1.0.0', 1)
                """).param("id", id).update();
        jdbc.sql("""
                INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid)
                VALUES (gen_random_uuid(), :n, :s, tstzrange(now() - interval '2 days', NULL))
                """).param("n", id).param("s", space).update();
        return id;
    }

    public NodeMessage message(UUID node, UUID space, String kind, Instant receivedAt, UUID msgId, Instant sentAt, String reason,
                               String body) {
        JsonNode json = mapper.readTree(body);
        return new NodeMessage(node, space, kind, receivedAt, msgId, sentAt, reason, 7, null, json);
    }

    public static UUID uuid7() {
        return UUID.fromString("0193a5bd-0000-7000-a000-" + String.format("%012x", SEQ.incrementAndGet() & 0xffffffffffffL));
    }

    public static NodeMessageHandler handler(List<NodeMessageHandler> handlers, String kind) {
        return handlers.stream().filter(h -> h.kind().equals(kind)).findFirst().orElseThrow();
    }
}
