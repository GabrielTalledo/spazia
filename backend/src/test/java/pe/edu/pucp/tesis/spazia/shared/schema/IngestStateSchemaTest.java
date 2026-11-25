package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.sql.Connection;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;

/** SPEC-006 R45 y R46: los CHECK de presencia, cuarentena y alcances del cubo rechazan valores fuera de lista (23514). */
class IngestStateSchemaTest {

    private static final String CHECK_VIOLATION = "23514";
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
    @DisplayName("R45: presence_event solo admite connected o disconnected")
    void presenceEventCheck() throws Exception {
        UUID node = Fx.node(c);
        assertThat(sqlState(() -> exec(c, "UPDATE node SET presence_event = 'reconnecting' WHERE node_id = ?", node)))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(exec(c, "UPDATE node SET presence_event = 'connected', presence_at = now() WHERE node_id = ?", node)).isEqualTo(1);
    }

    @Test
    @DisplayName("R46: quarantine_state solo admite quarantined o cut")
    void quarantineStateCheck() throws Exception {
        UUID node = Fx.node(c);
        assertThat(sqlState(() -> exec(c, "UPDATE node SET quarantine_state = 'banned' WHERE node_id = ?", node)))
                .isEqualTo(CHECK_VIOLATION);
        assertThat(exec(c, "UPDATE node SET quarantine_state = 'cut', quarantined_at = now() WHERE node_id = ?", node)).isEqualTo(1);
    }

    @Test
    @DisplayName("R46: rate_bucket admite los alcances de nodo y rechaza uno desconocido")
    void rateBucketScopes() throws Exception {
        assertThat(sqlState(() -> exec(c, "INSERT INTO rate_bucket (scope, subject_key, tokens) VALUES ('node_msg', 'n', 1)"))).isNull();
        assertThat(sqlState(() -> exec(c, "INSERT INTO rate_bucket (scope, subject_key, tokens) VALUES ('node_burst', 'n', 1)"))).isNull();
        assertThat(sqlState(() -> exec(c, "INSERT INTO rate_bucket (scope, subject_key, tokens) VALUES ('fleet', 'n', 1)")))
                .isEqualTo(CHECK_VIOLATION);
    }
}
