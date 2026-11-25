package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.sql.Connection;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;
import pe.edu.pucp.tesis.support.TestDatabase.IsolatedDatabase;

/** SPEC-001 R11 (b, c) y DLT-019: audit_log de solo inserción por privilegios y por el guardián del dueño. */
class AuditLogSchemaTest {

    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static IsolatedDatabase db;
    private static Connection owner;

    @BeforeAll
    static void open() throws Exception {
        db = TestDatabase.isolated();
        owner = db.owner();
        exec(owner, "INSERT INTO audit_log (ts, audit_log_id, actor_kind, action, entity_type, detail) "
                + "VALUES (now(), gen_random_uuid(), 'system', 'seed', 'space', '{}'::jsonb)");
    }

    @AfterAll
    static void close() throws Exception {
        owner.close();
    }

    @Test
    @DisplayName("SPEC-001 R11 (b): el dueño recibe 42501 en UPDATE, DELETE y TRUNCATE sobre la tabla padre y el motor registra la sentencia")
    void r11bOwnerGuard() throws Exception {
        long rows = count(owner, "SELECT count(*) FROM audit_log");
        assertThat(sqlState(() -> exec(owner, "UPDATE audit_log SET action = 'x'"))).isEqualTo(INSUFFICIENT_PRIVILEGE);
        assertThat(sqlState(() -> exec(owner, "DELETE FROM audit_log"))).isEqualTo(INSUFFICIENT_PRIVILEGE);
        assertThat(sqlState(() -> exec(owner, "TRUNCATE audit_log"))).isEqualTo(INSUFFICIENT_PRIVILEGE);
        assertThat(count(owner, "SELECT count(*) FROM audit_log")).isEqualTo(rows);
        assertThat(TestDatabase.engineLog()).contains("STATEMENT:  DELETE FROM audit_log", "STATEMENT:  TRUNCATE audit_log");
    }

    @Test
    @DisplayName("SPEC-001 R11 (a, parte de base): spazia_app recibe 42501 en UPDATE, DELETE y TRUNCATE y sí puede insertar")
    void r11aAppRejectedByPrivileges() throws Exception {
        try (Connection app = db.app()) {
            assertThat(sqlState(() -> exec(app, "UPDATE audit_log SET action = 'x'"))).isEqualTo(INSUFFICIENT_PRIVILEGE);
            assertThat(sqlState(() -> exec(app, "DELETE FROM audit_log"))).isEqualTo(INSUFFICIENT_PRIVILEGE);
            assertThat(sqlState(() -> exec(app, "TRUNCATE audit_log"))).isEqualTo(INSUFFICIENT_PRIVILEGE);
            assertThat(sqlState(() -> exec(app, "INSERT INTO audit_log (ts, audit_log_id, actor_kind, action, entity_type, detail) "
                    + "VALUES (now(), gen_random_uuid(), 'system', 'app', 'space', '{}'::jsonb)"))).isNull();
        }
    }

    @Test
    @DisplayName("SPEC-001 R11 (c): spazia_app no tiene UPDATE, DELETE, TRUNCATE, REFERENCES ni TRIGGER sobre audit_log y sus particiones, ni las posee")
    void r11cAppPrivileges() throws Exception {
        List<String> tables = List.of("audit_log");
        for (String t : tables) {
            for (String p : List.of("UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER")) {
                assertThat(count(owner, "SELECT count(*) FROM (SELECT has_table_privilege('spazia_app', ?::regclass, ?) AS h) x WHERE h",
                        t, p)).as(p + " sobre " + t).isZero();
            }
        }
        long partitions = count(owner, "SELECT count(*) FROM pg_inherits WHERE inhparent = 'audit_log'::regclass");
        assertThat(partitions).isGreaterThan(0);
        assertThat(count(owner, "SELECT count(*) FROM pg_inherits i JOIN pg_class p ON p.oid = i.inhrelid "
                + "WHERE i.inhparent = 'audit_log'::regclass AND (pg_get_userbyid(p.relowner) = 'spazia_app' "
                + "OR has_table_privilege('spazia_app', p.oid, 'UPDATE') OR has_table_privilege('spazia_app', p.oid, 'DELETE') "
                + "OR has_table_privilege('spazia_app', p.oid, 'TRUNCATE'))")).isZero();
        assertThat(count(owner, "SELECT count(*) FROM pg_class WHERE relname = 'audit_log' AND pg_get_userbyid(relowner) = 'spazia_app'")).isZero();
    }
}
