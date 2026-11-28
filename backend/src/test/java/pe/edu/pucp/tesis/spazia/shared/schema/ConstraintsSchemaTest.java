package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;
import pe.edu.pucp.tesis.support.TestDatabase.IsolatedDatabase;

/** SPEC-001 R2, R13, R17 y SPEC-006 R41: NOT NULL, CHECK de estado, de nulos, de Thing y de vocabulario de eventos. */
class ConstraintsSchemaTest {

    private static final String CHECK_VIOLATION = "23514";
    private static IsolatedDatabase db;
    private static Connection c;

    @BeforeAll
    static void open() throws Exception {
        db = TestDatabase.isolated();
        c = db.owner();
    }

    @AfterAll
    static void close() throws Exception {
        c.close();
    }

    @Test
    @DisplayName("SPEC-001 R2: space_id NOT NULL salvo command, scheduled_task y audit_log")
    void r2SpaceIdNotNull() throws Exception {
        List<String> nullable = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT table_name FROM information_schema.columns col WHERE table_schema = 'public' AND column_name = 'space_id' "
                        + "AND is_nullable = 'YES' AND EXISTS (SELECT 1 FROM information_schema.tables t "
                        + "WHERE t.table_schema = 'public' AND t.table_name = col.table_name AND t.table_type = 'BASE TABLE') "
                        + "AND NOT EXISTS (SELECT 1 FROM pg_inherits i WHERE i.inhrelid = to_regclass(col.table_name))")) {
            while (rs.next()) {
                nullable.add(rs.getString(1));
            }
        }
        assertThat(nullable).containsExactlyInAnyOrder("command", "scheduled_task", "audit_log",
                // F4 (SPEC-024 §2.1 E): catálogo de plataforma, space_id nulo = aplica a todos los espacios.
                "maintenance_plan_item", "model_rollout",
                // F4 (SPEC-019 §2.1 E): conversaciones y bloqueos del asistente sin espacio (consulta global).
                "ai_conversation", "ai_block_event");
    }

    @Test
    @DisplayName("SPEC-001 R2: toda columna status/state tiene un CHECK")
    void r2StatusStateHaveCheck() throws Exception {
        List<String> without = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT cl.relname || '.' || a.attname FROM pg_attribute a JOIN pg_class cl ON cl.oid = a.attrelid "
                        + "JOIN pg_namespace n ON n.oid = cl.relnamespace WHERE n.nspname = 'public' AND cl.relkind IN ('r','p') "
                        + "AND NOT cl.relispartition AND a.attname IN ('status','state') AND NOT a.attisdropped "
                        + "AND NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.conrelid = cl.oid AND k.contype = 'c' "
                        + "AND a.attnum = ANY (k.conkey))")) {
            while (rs.next()) {
                without.add(rs.getString(1));
            }
        }
        assertThat(without).isEmpty();
    }

    @Test
    @DisplayName("SPEC-001 R2: un estado fuera del CHECK se rechaza")
    void r2InvalidStatusRejected() {
        assertThat(sqlState(() -> exec(c, "INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, "
                + "public_data_enabled, status) VALUES (?, 'x', 'abcdefghij', 'court', 1, '{}'::jsonb, '#112233', false, 'bogus')",
                UUID.randomUUID()))).isEqualTo(CHECK_VIOLATION);
    }

    @Test
    @DisplayName("SPEC-001 R13: conteo skipped con count nulo; ok con count nulo se rechaza")
    void r13OccupancyNullRules() throws Exception {
        UUID space = Fx.space(c);
        Fx.variable(c, space, 4);
        UUID zone = Fx.zone(c, space);
        UUID node = Fx.node(c);
        String insert = "INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id) "
                + "VALUES (?, ?, now(), ?, ?, 1, 1, ?, ?)";
        assertThat(sqlState(() -> exec(c, insert, space, zone, null, "skipped", node, UUID.randomUUID()))).isNull();
        assertThat(sqlState(() -> exec(c, insert.replace("now()", "now() - interval '1 minute'"),
                space, zone, null, "ok", node, UUID.randomUUID()))).isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> exec(c, insert.replace("now()", "now() - interval '2 minutes'"),
                space, zone, (short) 3, "skipped", node, UUID.randomUUID()))).isEqualTo(CHECK_VIOLATION);
    }

    @Test
    @DisplayName("SPEC-001 R13 (INV-03): una lectura sin muestras no guarda cero; con muestras exige media, mínimo y máximo")
    void r13ReadingNeverZeroForMissing() throws Exception {
        UUID space = Fx.space(c);
        Fx.variable(c, space, 1);
        UUID node = Fx.node(c);
        String insert = "INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) "
                + "VALUES (?, 1, now(), ?, ?, ?, ?, ?, ?)";
        assertThat(sqlState(() -> exec(c, insert, space, 0f, 0f, 0f, (short) 0, node, UUID.randomUUID()))).isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> exec(c, insert, space, null, null, null, (short) 5, node, UUID.randomUUID()))).isEqualTo(CHECK_VIOLATION);
        assertThat(sqlState(() -> exec(c, insert, space, null, null, null, (short) 0, node, UUID.randomUUID()))).isNull();
    }

    @Test
    @DisplayName("SPEC-001 R17 (INV-06): thing_name distinto de node_id::text se rechaza con 23514, al insertar y al actualizar")
    void r17ThingName() throws Exception {
        String insert = "INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version) "
                + "VALUES (?, ?, 'rpi5', false, true, 'active', '1', 1)";
        assertThat(sqlState(() -> exec(c, insert, UUID.randomUUID(), "otro-nombre"))).isEqualTo(CHECK_VIOLATION);
        UUID node = Fx.node(c);
        assertThat(sqlState(() -> exec(c, "UPDATE node SET thing_name = 'otro' WHERE node_id = ?", node))).isEqualTo(CHECK_VIOLATION);
    }

    @Test
    @DisplayName("SPEC-006 R41: event con kind fuera del enum y ack con node_started se rechazan con 23514")
    void r41EventKind() throws Exception {
        UUID node = Fx.node(c);
        String event = "INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, payload, sent_at, received_at) "
                + "VALUES (gen_random_uuid(), ?, gen_random_uuid(), 'event', ?, '{}'::jsonb, now(), now())";
        assertThat(sqlState(() -> exec(c, event, node, "node_started"))).isNull();
        assertThat(sqlState(() -> exec(c, event, node, "inventado"))).isEqualTo(CHECK_VIOLATION);
        String ack = "INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, command_id, payload, sent_at, received_at) "
                + "VALUES (gen_random_uuid(), ?, gen_random_uuid(), 'ack', ?, gen_random_uuid(), '{}'::jsonb, now(), now())";
        assertThat(sqlState(() -> exec(c, ack, node, "node_started"))).isEqualTo(CHECK_VIOLATION);
        assertThat(Set.of("received", "executing", "succeeded", "failed", "expired")).allSatisfy(
                k -> assertThat(sqlState(() -> exec(c, ack, node, k))).isNull());
    }
}
