package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** INV-02 e INV-06: las partes de una captura de validación entran por la ingesta una sola vez y solo del nodo pedido. */
@SpringBootTest
class ValidationMessageHandlerIT {

    @Autowired
    IngestPipeline processor;
    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    private record Capture(UUID node, UUID otherNode, UUID command, UUID session) {
    }

    @Test
    @DisplayName("Una parte repetida cuenta una vez y la de un nodo ajeno a la orden se rechaza")
    void storedOnceAndForeignRejected() throws Exception {
        Capture c = pendingCapture();
        String body = part(c.node(), c.command(), c.session());
        assertThat(processor.process(body, Map.of(), null).accepted()).isTrue();
        processor.process(body, Map.of(), null);
        assertThat(processor.process(part(c.otherNode(), c.command(), c.session()), Map.of(), null).reason())
                .isEqualTo(RejectReason.SCHEMA_INVALID);

        awaitCaptured(c.session());
        assertThat(parts(c.session())).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-01: si el núcleo cae antes de confirmar, la reentrega sin acuse guarda la parte una sola vez")
    void redeliveryAfterCrashBeforeAck() throws Exception {
        Capture c = pendingCapture();
        String body = part(c.node(), c.command(), c.session());
        // La caída antes del commit deja el mensaje en la cola (SqsIngestTest) y ningún rastro que lo haga pasar por repetido.
        tx.executeWithoutResult(s -> {
            try {
                assertThat(processor.process(body, Map.of(), null).accepted()).isTrue();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            s.setRollbackOnly();
        });
        assertThat(parts(c.session())).isZero();

        assertThat(processor.process(body, Map.of(), null).accepted()).isTrue();
        awaitCaptured(c.session());
        assertThat(parts(c.session())).isEqualTo(1);
    }

    private Capture pendingCapture() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        UUID other = fx.node(fx.space(1));
        UUID user = SessionFixture.create(jdbc, "admin", space).id();
        UUID campaign = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        UUID command = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO command (command_id, node_id, space_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at)
                VALUES (?, ?, ?, 'run_validation_capture', 'maintenance', '{}'::jsonb, 'sent', 'task', ?, now(), now() + interval '5 minutes')
                """).param(command).param(node).param(space).param(session).update();
        jdbc.sql("INSERT INTO validation_campaign (campaign_id, space_id, node_id, name, zones_version, created_by) VALUES (?, ?, ?, 'c', 3, ?)")
                .param(campaign).param(space).param(node).param(user).update();
        jdbc.sql("""
                INSERT INTO validation_session (session_id, space_id, campaign_id, starts_at, duration_s, state, command_id)
                VALUES (?, ?, ?, now(), 60, 'sent', ?)
                """).param(session).param(space).param(campaign).param(command).update();
        return new Capture(node, other, command, session);
    }

    private void awaitCaptured(UUID session) {
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> "captured".equals(jdbc
                .sql("SELECT state FROM validation_session WHERE session_id = ?").param(session).query(String.class).single()));
    }

    private int parts(UUID session) {
        return jdbc.sql("SELECT count(*) FROM validation_session_part WHERE session_id = ?").param(session).query(Integer.class)
                .single();
    }

    private static String part(UUID node, UUID command, UUID session) throws Exception {
        ObjectNode body = (ObjectNode) JsonMapper.shared()
                .readTree(Files.readString(Path.of("../contracts/examples/validation/valid/one-part.json")));
        body.put("node_id", node.toString()).put("kind", "validation").put("received_at", System.currentTimeMillis())
                .put("command_id", command.toString()).put("session_id", session.toString()).put("sent_at", IngestPipelineTest.now());
        return body.toString();
    }
}
