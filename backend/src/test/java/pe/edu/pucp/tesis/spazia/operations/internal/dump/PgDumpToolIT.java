package pe.edu.pucp.tesis.spazia.operations.internal.dump;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import pe.edu.pucp.tesis.support.TestDatabase;

/** El volcado real de la tarea {@code dump} (SPEC-024 R16): con el rol de la aplicación, sin dobles, y legible por pg_restore. */
class PgDumpToolIT {

    private static final String ARCHIVE = "/tmp/spazia-it.dump";

    /** Tablas con datos propios: fuera de cron y del catálogo; de una extensión, solo las que ella declara volcables. */
    private static final String TABLES = """
            SELECT n.nspname || ' ' || c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
             WHERE c.relkind = 'r' AND n.nspname NOT IN ('cron', 'information_schema') AND left(n.nspname, 3) <> 'pg_'
               AND (NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass AND d.objid = c.oid AND d.deptype = 'e')
                    OR EXISTS (SELECT 1 FROM pg_extension e WHERE c.oid = ANY (e.extconfig)))
            """;

    @Test
    void applicationRoleDumpsEveryTableAndTheArchiveIsReadable() throws Exception {
        TestDatabase.migrateCronDatabase();
        // Dentro del contenedor la base se ve en localhost:5432.
        PgDumpTool tool = new PgDumpTool("jdbc:postgresql://localhost:5432/postgres", TestDatabase.APP_USER,
                TestDatabase.APP_PASSWORD, "pg_dump");
        List<String> command = new ArrayList<>(List.of("env"));
        tool.environment().forEach((name, value) -> command.add(name + "=" + value));
        command.addAll(tool.command(ARCHIVE));

        ExecResult dump = TestDatabase.exec(command.toArray(String[]::new));
        assertThat(dump.getExitCode()).as(dump.getStderr()).isZero();

        ExecResult list = TestDatabase.exec("pg_restore", "--list", ARCHIVE);
        assertThat(list.getExitCode()).as(list.getStderr()).isZero();
        List<String> tables = tables();
        assertThat(tables).contains("public flyway_schema_history", "partman part_config");
        assertThat(tables).allSatisfy(table -> assertThat(list.getStdout()).contains("TABLE DATA " + table + " "));
        assertThat(list.getStdout()).doesNotContain("TABLE DATA cron ");
    }

    @Test
    void keepsTheTlsRequirementsOfTheApplicationUrl() {
        PgDumpTool tool = new PgDumpTool("jdbc:postgresql://db.example:6543/spazia?sslmode=verify-full&sslrootcert=/etc/ca.pem",
                "spazia_app", "", "pg_dump");

        assertThat(tool.environment()).containsOnly(
                java.util.Map.entry("PGSSLMODE", "verify-full"), java.util.Map.entry("PGSSLROOTCERT", "/etc/ca.pem"));
        assertThat(tool.command("out")).containsSequence("-h", "db.example", "-p", "6543")
                .containsSequence("-d", "spazia")
                .contains("--no-password", "--exclude-table-data=cron.*")
                .doesNotContain("--enable-row-security");
    }

    private static List<String> tables() throws Exception {
        List<String> tables = new ArrayList<>();
        try (Connection c = TestDatabase.admin("postgres"); Statement s = c.createStatement(); ResultSet r = s.executeQuery(TABLES)) {
            while (r.next()) {
                tables.add(r.getString(1));
            }
        }
        return tables;
    }
}
