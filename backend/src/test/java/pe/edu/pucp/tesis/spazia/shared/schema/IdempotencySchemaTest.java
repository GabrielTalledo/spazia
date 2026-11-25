package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.sql.Connection;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;

/** SPEC-001 R4, R5 y R16 (INV-02, INV-10): idempotencia por clave natural, regla ts_skewed (AP-06) y deduplicación de notificaciones. */
class IdempotencySchemaTest {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";

    private static final String AP06_READING = "INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id, ts_skewed) "
            + "VALUES (?, 1, date_trunc('day', now()) - interval '1 day', ?, ?, ?, 1, ?, gen_random_uuid(), ?) "
            + "ON CONFLICT (space_id, variable_id, ts) DO UPDATE SET mean = excluded.mean, min = excluded.min, max = excluded.max, "
            + "ts_skewed = excluded.ts_skewed WHERE reading_minute.ts_skewed AND NOT excluded.ts_skewed";

    private static Connection c;

    @BeforeAll
    static void open() throws Exception {
        c = TestDatabase.isolated().owner();
    }

    @AfterAll
    static void close() throws Exception {
        c.close();
    }

    @Test
    @DisplayName("SPEC-001 R4 (INV-02): un event o ack con el mismo (node_id, msg_id) no crea una segunda fila")
    void r4DuplicateMessageRejected() throws Exception {
        UUID node = Fx.node(c);
        UUID msg = UUID.randomUUID();
        String insert = "INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, command_id, payload, sent_at, received_at) "
                + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, '{}'::jsonb, now(), now())";
        assertThat(exec(c, insert, node, msg, "event", "node_started", null)).isEqualTo(1);
        assertThat(sqlState(() -> exec(c, insert, node, msg, "event", "node_started", null))).isEqualTo(UNIQUE_VIOLATION);
        assertThat(exec(c, insert + " ON CONFLICT (node_id, msg_id) DO NOTHING", node, msg, "event", "node_started", null)).isZero();
        UUID ackMsg = UUID.randomUUID();
        assertThat(exec(c, insert, node, ackMsg, "ack", "received", UUID.randomUUID())).isEqualTo(1);
        assertThat(sqlState(() -> exec(c, insert, node, ackMsg, "ack", "received", UUID.randomUUID()))).isEqualTo(UNIQUE_VIOLATION);
        assertThat(count(c, "SELECT count(*) FROM node_event WHERE node_id = ?", node)).isEqualTo(2);
    }

    @Test
    @DisplayName("SPEC-001 R5 (AP-06): una fila desfasada no desplaza a la correcta; la correcta reemplaza a la desfasada; 5 reenvíos = 1 fila")
    void r5SkewRuleAndNoDuplicates() throws Exception {
        UUID space = Fx.space(c);
        Fx.variable(c, space, 1);
        UUID node = Fx.node(c);
        // La correcta permanece cuando llega la desfasada.
        for (int i = 0; i < 5; i++) {
            exec(c, AP06_READING, space, 20f, 19f, 21f, node, false);
        }
        exec(c, AP06_READING, space, 99f, 99f, 99f, node, true);
        assertThat(count(c, "SELECT count(*) FROM reading_minute WHERE space_id = ?", space)).isEqualTo(1);
        assertThat(count(c, "SELECT mean::int FROM reading_minute WHERE space_id = ?", space)).isEqualTo(20);
        // La desfasada es reemplazada por la correcta.
        UUID other = Fx.space(c);
        Fx.variable(c, other, 1);
        exec(c, AP06_READING, other, 99f, 99f, 99f, node, true);
        for (int i = 0; i < 5; i++) {
            exec(c, AP06_READING, other, 18f, 17f, 19f, node, false);
        }
        assertThat(count(c, "SELECT count(*) FROM reading_minute WHERE space_id = ?", other)).isEqualTo(1);
        assertThat(count(c, "SELECT mean::int FROM reading_minute WHERE space_id = ?", other)).isEqualTo(18);
        assertThat(count(c, "SELECT count(*) FROM reading_minute WHERE space_id = ? AND ts_skewed", other)).isZero();
    }

    @Test
    @DisplayName("SPEC-001 R5 (AP-06): el conteo de ocupación repetido 5 veces deja 1 fila y respeta la regla ts_skewed")
    void r5OccupancyCount() throws Exception {
        UUID space = Fx.space(c);
        Fx.variable(c, space, 4);
        UUID zone = Fx.zone(c, space);
        UUID node = Fx.node(c);
        String day = "date_trunc('day', now()) - interval '1 day'";
        exec(c, "INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id, ts_skewed) "
                + "VALUES (?, ?, " + day + ", 9, 'ok', 1, 1, ?, gen_random_uuid(), true)", space, zone, node);
        String fixed = "INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id, ts_skewed) "
                + "VALUES (?, ?, " + day + ", ?, 'ok', 1, 1, ?, gen_random_uuid(), ?) "
                + "ON CONFLICT (space_id, zone_id, ts) DO UPDATE SET count = excluded.count, ts_skewed = excluded.ts_skewed "
                + "WHERE occupancy_count.ts_skewed AND NOT excluded.ts_skewed";
        for (int i = 0; i < 5; i++) {
            exec(c, fixed, space, zone, (short) 4, node, false);
        }
        assertThat(count(c, "SELECT count(*) FROM occupancy_count WHERE space_id = ?", space)).isEqualTo(1);
        assertThat(count(c, "SELECT count FROM occupancy_count WHERE space_id = ?", space)).isEqualTo(4);
    }

    @Test
    @DisplayName("SPEC-001 R16 (INV-10): la misma alerta, destinatario y canal no se encola dos veces; estados y reintentos acotados")
    void r16NotificationDedup() throws Exception {
        UUID space = Fx.space(c);
        UUID operator = Fx.user(c, "operator");
        UUID admin = Fx.user(c, "admin");
        UUID source = UUID.randomUUID();
        String insert = "INSERT INTO notification (notification_id, space_id, source_kind, source_id, recipient_id, stage, channel, state, "
                + "attempts, next_attempt_at, template_code, payload) VALUES (gen_random_uuid(), ?, 'system', ?, ?, ?, ?, ?, ?, now(), 't', '{}'::jsonb)";
        assertThat(exec(c, insert, space, source, operator, "initial", "email", "sent", (short) 0)).isEqualTo(1);
        assertThat(sqlState(() -> exec(c, insert, space, source, operator, "initial", "email", "pending", (short) 0))).isEqualTo(UNIQUE_VIOLATION);
        assertThat(sqlState(() -> exec(c, insert, space, UUID.randomUUID(), operator, "initial", "email", "pending_budget", (short) 0))).isNull();
        assertThat(sqlState(() -> exec(c, insert, space, UUID.randomUUID(), operator, "initial", "email", "pending", (short) 4))).isEqualTo(CHECK_VIOLATION);

        // Escalamiento: solo los pares (destinatario, canal) que aún no recibieron la alerta.
        UUID alertSource = UUID.randomUUID();
        exec(c, insert, space, alertSource, operator, "initial", "platform", "sent", (short) 0);
        String escalate = insert + " ON CONFLICT DO NOTHING";
        int created = exec(c, escalate, space, alertSource, admin, "escalation", "platform", "pending", (short) 0)
                + exec(c, escalate, space, alertSource, operator, "escalation", "email", "pending", (short) 0)
                + exec(c, escalate, space, alertSource, operator, "escalation", "platform", "pending", (short) 0);
        assertThat(created).isEqualTo(2);
        assertThat(count(c, "SELECT count(*) FROM notification WHERE source_id = ? AND stage = 'escalation'", alertSource)).isEqualTo(2);
    }
}
