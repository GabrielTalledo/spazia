package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;

/** SPEC-006 R38: particiones desde now()-retención hasta el premake, sin partición por defecto, y mantenimiento horario en pg_cron. */
class PartitionCreationSchemaTest {

    /** tabla, columna de control, premake, retención en SQL. */
    static final List<Object[]> TABLES = List.of(
            new Object[] {"reading_minute", "ts", 3, "90 days"},
            new Object[] {"occupancy_count", "ts", 3, "90 days"},
            new Object[] {"node_heartbeat", "ts", 3, "90 days"},
            new Object[] {"app_log", "ts", 7, "30 days"},
            new Object[] {"audit_log", "ts", 3, "1 year"},
            new Object[] {"reading_hour", "hour", 1, "2 years"},
            new Object[] {"occupancy_hour", "hour", 1, "2 years"});

    /** Límites de cada partición hija: columnas lo, hi. */
    static String bounds(String table) {
        return "SELECT (regexp_match(pg_get_expr(c.relpartbound, c.oid), 'FROM \\(''([^'']+)''\\) TO \\(''([^'']+)''\\)'))[1]::timestamptz AS lo, "
                + "(regexp_match(pg_get_expr(c.relpartbound, c.oid), 'FROM \\(''([^'']+)''\\) TO \\(''([^'']+)''\\)'))[2]::timestamptz AS hi, "
                + "c.oid AS oid FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid WHERE i.inhparent = 'public." + table + "'::regclass";
    }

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
    @DisplayName("SPEC-006 R38: la partición más antigua cubre now()-retención y existen al menos premake particiones futuras")
    void r38OldestAndPremake() throws Exception {
        for (Object[] t : TABLES) {
            String table = (String) t[0];
            String retention = (String) t[3];
            assertThat(count(c, "SELECT count(*) FROM (" + bounds(table) + ") b WHERE lo <= now() - interval '" + retention + "'"))
                    .as("partición que cubre now()-" + retention + " en " + table).isGreaterThanOrEqualTo(1);
            assertThat(count(c, "SELECT count(*) FROM (" + bounds(table) + ") b WHERE lo > now()"))
                    .as("particiones futuras de " + table).isGreaterThanOrEqualTo(((Integer) t[2]).longValue());
            assertThat(count(c, "SELECT count(*) FROM partman.part_config WHERE parent_table = 'public." + table + "' AND retention = '" + retention
                    + "' AND NOT retention_keep_table"))
                    .as("retención en part_config de " + table).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("SPEC-006 R38: no hay partición por defecto y una fila fuera de rango se rechaza")
    void r38NoDefaultPartitionAndOutOfRangeRejected() throws Exception {
        for (Object[] t : TABLES) {
            String table = (String) t[0];
            assertThat(count(c, "SELECT count(*) FROM pg_inherits i JOIN pg_class k ON k.oid = i.inhrelid "
                    + "WHERE i.inhparent = 'public." + table + "'::regclass AND pg_get_expr(k.relpartbound, k.oid) = 'DEFAULT'"))
                    .as("partición por defecto de " + table).isZero();
        }
        // Una fila de hace 10 años no cabe en ninguna partición (23514: no partition of relation found).
        assertThat(sqlState(() -> exec(c, "INSERT INTO app_log (ts, app_log_id, level, module, message) "
                + "VALUES (now() - interval '10 years', gen_random_uuid(), 'info', 'm', 'x')"))).isEqualTo("23514");
        assertThat(sqlState(() -> exec(c, "INSERT INTO audit_log (ts, audit_log_id, actor_kind, action, entity_type, detail) "
                + "VALUES (now() + interval '10 years', gen_random_uuid(), 'system', 'a', 'e', '{}'::jsonb)"))).isEqualTo("23514");
    }

    @Test
    @DisplayName("SPEC-006 R38: el mantenimiento horario de pg_partman y las purgas quedan agendados en cron.job (base con pg_cron)")
    void r38CronJobs() throws Exception {
        List<String[]> calls = scheduleCalls();
        assertThat(calls).extracting(a -> a[0]).contains("spazia_partman_maintenance", "spazia_restrict_log_partitions");
        assertThat(calls).filteredOn(a -> a[0].startsWith("spazia_purge_")).hasSize(10);
        try (Connection admin = TestDatabase.admin("postgres"); Statement s = admin.createStatement()) {
            s.execute("CREATE EXTENSION IF NOT EXISTS pg_cron");
            try {
                for (String[] call : calls) {
                    s.execute("SELECT cron.schedule('" + call[0] + "_t', '" + call[1] + "', '" + call[2] + "')");
                }
                try (ResultSet rs = s.executeQuery("SELECT schedule, command FROM cron.job WHERE jobname = 'spazia_partman_maintenance_t'")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("5 * * * *");
                    assertThat(rs.getString(2)).isEqualTo("CALL partman.run_maintenance_proc()");
                }
                assertThat(count(admin, "SELECT count(*) FROM cron.job WHERE jobname LIKE 'spazia\\_%\\_t'")).isEqualTo(calls.size());
            } finally {
                s.execute("SELECT cron.unschedule(jobid) FROM cron.job WHERE jobname LIKE 'spazia\\_%\\_t'");
            }
        }
        for (String[] call : calls) {
            if (call[0].startsWith("spazia_purge_")) {
                String proc = call[2].replace("CALL public.", "").replace("()", "");
                assertThat(count(c, "SELECT count(*) FROM pg_proc WHERE proname = '" + proc + "' AND prokind = 'p'")).as(proc).isEqualTo(1);
            }
        }
    }

    /** Las llamadas spazia_schedule(job, cron, comando) de todas las migraciones. */
    private static List<String[]> scheduleCalls() throws IOException {
        Pattern p = Pattern.compile("SELECT spazia_schedule\\('([^']+)',\\s*'([^']+)',\\s*'([^']+)'\\)");
        List<String[]> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src", "main", "resources", "db", "migration"))) {
            for (Path f : files.filter(x -> x.toString().endsWith(".sql")).toList()) {
                Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    out.add(new String[] {m.group(1), m.group(2), m.group(3)});
                }
            }
        }
        return out;
    }
}
