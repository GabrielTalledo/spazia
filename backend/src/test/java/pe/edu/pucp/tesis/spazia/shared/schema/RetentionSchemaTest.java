package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.run;
import static pe.edu.pucp.tesis.spazia.shared.schema.PartitionCreationSchemaTest.bounds;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;

/** SPEC-001 R9 (D-18, R-47, DLT-025): borrado de particiones enteras con pg_partman y purga por lotes de 1000 de las tablas de bajo volumen. */
class RetentionSchemaTest {

    /** tabla, retención, intervalo de partición, paso de generación, pasos hacia atrás, premake, plantilla de inserción. */
    private record PartitionedCase(String table, String retention, String interval, String step, int back, int premake, String insert) { }

    private static final String ROW_TAIL = " FROM generate_series(0, %d) g";

    private static final List<PartitionedCase> CASES = List.of(
            new PartitionedCase("reading_minute", "90 days", "31 days", "1 month", 6, 3,
                    "INSERT INTO reading_minute (space_id, variable_id, ts, n, node_id, msg_id) SELECT ?, 1, now() - g * interval '1 month', 0, ?, gen_random_uuid()"),
            new PartitionedCase("occupancy_count", "90 days", "31 days", "1 month", 6, 3,
                    "INSERT INTO occupancy_count (space_id, zone_id, ts, quality, config_version, zone_version, node_id, msg_id) "
                            + "SELECT ?, ?, now() - g * interval '1 month', 'skipped', 1, 1, ?, gen_random_uuid()"),
            new PartitionedCase("node_heartbeat", "90 days", "31 days", "1 month", 6, 3,
                    "INSERT INTO node_heartbeat (node_id, ts, msg_id, uptime_s, cpu_pct, mem_pct, disk_pct, soc_temp_c, throttled, queue_depth, "
                            + "link_type, agent_version, config_version) SELECT ?, now() - g * interval '1 month', gen_random_uuid(), 1, 1, 1, 1, 40, false, 0, 'wifi', '1', 1"),
            new PartitionedCase("app_log", "30 days", "1 day", "1 day", 33, 7,
                    "INSERT INTO app_log (ts, app_log_id, level, module, message) SELECT now() - g * interval '1 day', gen_random_uuid(), 'info', 'm', 'x'"),
            new PartitionedCase("audit_log", "1 year", "31 days", "1 month", 15, 3,
                    "INSERT INTO audit_log (ts, audit_log_id, actor_kind, action, entity_type, detail) "
                            + "SELECT now() - g * interval '1 month', gen_random_uuid(), 'system', 'a', 'e', '{}'::jsonb"),
            new PartitionedCase("reading_hour", "2 years", "366 days", "1 year", 5, 1,
                    "INSERT INTO reading_hour (space_id, variable_id, hour, sum, n) SELECT ?, 1, now() - g * interval '1 year', 0, 0"),
            new PartitionedCase("occupancy_hour", "2 years", "366 days", "1 year", 5, 1,
                    "INSERT INTO occupancy_hour (space_id, zone_id, hour, n_valid, n_expected) SELECT ?, ?, now() - g * interval '1 year', 0, 0"));

    private static Connection c;
    private static UUID space;
    private static UUID zone;
    private static UUID node;

    @BeforeAll
    static void open() throws Exception {
        c = TestDatabase.isolated().owner();
        space = Fx.space(c);
        Fx.variable(c, space, 1);
        zone = Fx.zone(c, space);
        node = Fx.node(c);
    }

    @AfterAll
    static void close() throws Exception {
        c.close();
    }

    @Test
    @DisplayName("SPEC-001 R9 (a, b, c, d): el mantenimiento borra particiones enteras, conserva retención + 1 intervalo, repone el premake y no ejecuta DELETE")
    void r9PartitionMaintenance() throws Exception {
        for (PartitionedCase t : CASES) {
            run(c, "SELECT partman.create_partition_time('public." + t.table + "', ARRAY(SELECT date_trunc('" + t.step.split(" ")[1] + "', now() - g * interval '" + t.step
                    + "') FROM generate_series(0, " + t.back + ") g))");
            Object[] args = switch (t.table) {
                case "reading_minute" -> new Object[] {space, node};
                case "reading_hour" -> new Object[] {space};
                case "occupancy_count" -> new Object[] {space, zone, node};
                case "node_heartbeat" -> new Object[] {node};
                case "occupancy_hour" -> new Object[] {space, zone};
                default -> new Object[] {};
            };
            assertThat(exec(c, t.insert + String.format(ROW_TAIL, t.back), args)).isEqualTo(t.back + 1);
        }
        long before = count(c, "SELECT count(*) FROM app_log");
        assertThat(before).isEqualTo(34);

        try (Statement s = c.createStatement()) {
            s.execute("SELECT partman.run_maintenance(p_analyze := false)");
            s.execute("SELECT pg_stat_force_next_flush()");
        }

        for (PartitionedCase t : CASES) {
            String ret = "now() - interval '" + t.retention + "'";
            assertThat(count(c, "SELECT count(*) FROM (" + bounds(t.table) + ") b WHERE hi < " + ret))
                    .as("(a) particiones vencidas en " + t.table).isZero();
            assertThat(count(c, "SELECT count(*) FROM (" + bounds(t.table) + ") b WHERE lo < " + ret + " - interval '" + t.interval + "'"))
                    .as("(b) más de retención + 1 intervalo en " + t.table).isZero();
            assertThat(count(c, "SELECT count(*) FROM (" + bounds(t.table) + ") b WHERE lo > now()"))
                    .as("(c) premake de " + t.table).isGreaterThanOrEqualTo(t.premake);
            assertThat(count(c, "SELECT coalesce(sum(n_tup_del), 0) FROM pg_stat_user_tables WHERE relid IN (SELECT oid FROM ("
                    + bounds(t.table) + ") b)")).as("(d) DELETE sobre " + t.table).isZero();
            // Solo se retiran particiones enteras: toda fila vencida de cada partición viva sigue allí.
            long rows = count(c, "SELECT count(*) FROM " + t.table);
            assertThat(rows).as("filas conservadas en " + t.table).isGreaterThan(0).isLessThan(t.back + 1);
        }
    }

    @Test
    @DisplayName("SPEC-001 R9 (DLT-025): purge_node_event deja 0 filas vencidas, conserva las recientes y ningún lote supera 1000")
    void r9PurgeNodeEvent() throws Exception {
        UUID n = Fx.node(c);
        String insert = "INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, payload, sent_at, received_at) "
                + "SELECT gen_random_uuid(), ?, gen_random_uuid(), 'event', 'node_started', '{}'::jsonb, now(), now() - interval '%s' FROM generate_series(1, %d)";
        purge("node_event", "purge_node_event", "received_at < now() - interval '90 days'",
                insert.formatted("100 days", 2500), insert.formatted("1 day", 5), n);
    }

    @Test
    @DisplayName("SPEC-001 R9 (DLT-025): purge_command purga solo órdenes en estado final vencidas, en lotes ≤ 1000")
    void r9PurgeCommand() throws Exception {
        UUID n = Fx.node(c);
        String insert = "INSERT INTO command (command_id, node_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at) "
                + "SELECT gen_random_uuid(), ?, 'ping', 'interactive', '{}'::jsonb, 'succeeded', 'user', gen_random_uuid(), now() - interval '%s', now() "
                + "FROM generate_series(1, %d)";
        purge("command", "purge_command", "created_at < now() - interval '90 days'",
                insert.formatted("100 days", 2500), insert.formatted("1 day", 5), n);
        // Una orden no terminal vencida no se purga.
        exec(c, "INSERT INTO command (command_id, node_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at) "
                + "VALUES (gen_random_uuid(), ?, 'ping', 'interactive', '{}'::jsonb, 'sent', 'user', gen_random_uuid(), now() - interval '200 days', now())", n);
        run(c, "CALL purge_command()");
        assertThat(count(c, "SELECT count(*) FROM command WHERE state = 'sent' AND node_id = ?", n)).isEqualTo(1);
    }

    @Test
    @DisplayName("SPEC-001 R9 (DLT-025): purge_notification purga las enviadas vencidas en lotes ≤ 1000")
    void r9PurgeNotification() throws Exception {
        UUID user = Fx.user(c, "user");
        String insert = "INSERT INTO notification (notification_id, space_id, source_kind, source_id, recipient_id, stage, channel, state, "
                + "next_attempt_at, template_code, payload, created_at) SELECT gen_random_uuid(), ?, 'system', gen_random_uuid(), ?, 'initial', "
                + "'platform', 'sent', now(), 't', '{}'::jsonb, now() - interval '%s' FROM generate_series(1, %d)";
        purge("notification", "purge_notification", "created_at < now() - interval '90 days'",
                insert.formatted("100 days", 2500), insert.formatted("1 day", 5), space, user);
    }

    @Test
    @DisplayName("SPEC-001 R9 (DLT-025): purge_reservation borra reservas vencidas con su franja, en lotes ≤ 1000")
    void r9PurgeReservation() throws Exception {
        UUID user = Fx.user(c, "user");
        UUID own = Fx.space(c);
        String insert = "WITH s AS (INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) SELECT gen_random_uuid(), ?, "
                + "tstzrange(now() - interval '%s' + g * interval '2 hours', now() - interval '%s' + g * interval '2 hours' + interval '1 hour'), "
                + "'reservation', 'active' FROM generate_series(1, %d) g RETURNING calendar_slot_id, lower(slot) AS l, upper(slot) AS u) "
                + "INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, party_size) "
                + "SELECT gen_random_uuid(), ?, calendar_slot_id, ?, 'completed', l, u, 1 FROM s";
        purge("reservation", "purge_reservation", "ends_at < now() - interval '12 months'",
                insert.formatted("600 days", "600 days", 1500), insert.formatted("1 day", "1 day", 5), own, own, user);
        assertThat(count(c, "SELECT count(*) FROM calendar_slot WHERE space_id = ?", own)).as("franjas restantes").isEqualTo(5);
    }

    /** Siembra filas vencidas y recientes, purga con un sondeo de tamaño de lote y comprueba las tres condiciones de R9. */
    private static void purge(String table, String procedure, String expired, String oldSql, String recentSql, Object... args) throws Exception {
        exec(c, "CREATE TABLE IF NOT EXISTS purge_probe (tbl text, n integer)");
        exec(c, "DELETE FROM purge_probe WHERE tbl = '" + table + "'");
        exec(c, "CREATE OR REPLACE FUNCTION probe_" + table + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "INSERT INTO purge_probe SELECT '" + table + "', count(*) FROM old_rows; RETURN NULL; END $$");
        exec(c, "DROP TRIGGER IF EXISTS trg_probe ON " + table);
        exec(c, "CREATE TRIGGER trg_probe AFTER DELETE ON " + table + " REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION probe_" + table + "()");
        long recentBefore = count(c, "SELECT count(*) FROM " + table + " WHERE NOT (" + expired + ")");
        exec(c, oldSql, args);
        exec(c, recentSql, args);
        long expiredBefore = count(c, "SELECT count(*) FROM " + table + " WHERE " + expired);
        assertThat(expiredBefore).isGreaterThanOrEqualTo(1500);

        run(c, "CALL " + procedure + "()");

        assertThat(count(c, "SELECT count(*) FROM " + table + " WHERE " + expired)).as("filas vencidas restantes").isZero();
        assertThat(count(c, "SELECT count(*) FROM " + table + " WHERE NOT (" + expired + ")")).as("filas dentro de la retención").isEqualTo(recentBefore + 5);
        assertThat(count(c, "SELECT coalesce(max(n), 0) FROM purge_probe WHERE tbl = '" + table + "'")).as("lote más grande").isLessThanOrEqualTo(1000);
        assertThat(count(c, "SELECT count(*) FROM purge_probe WHERE tbl = '" + table + "' AND n > 0")).as("lotes").isGreaterThanOrEqualTo(2);
    }
}
