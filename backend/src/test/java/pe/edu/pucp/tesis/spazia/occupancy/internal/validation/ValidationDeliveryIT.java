package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.devices.ValidationResultReceived;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** INV-01 e INV-02: la parte se guarda en la transacción de la ingesta; si falla, no hay acuse y la reentrega no duplica. */
@SpringBootTest
class ValidationDeliveryIT {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    ApplicationEventPublisher events;
    @Autowired
    TransactionTemplate tx;
    @MockitoSpyBean
    ValidationStore store;

    @Test
    @DisplayName("INV-01: un fallo al guardar la parte deshace la ingesta y la reentrega la guarda una sola vez, sin esperas")
    void failureRollsBackIngestAndRedeliveryStoresOnce() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        UUID user = SessionFixture.create(jdbc, "admin", space).id();
        UUID campaign = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        jdbc.sql("INSERT INTO validation_campaign (campaign_id, space_id, node_id, name, zones_version, created_by) VALUES (?, ?, ?, 'c', 1, ?)")
                .param(campaign).param(space).param(node).param(user).update();
        jdbc.sql("""
                INSERT INTO validation_session (session_id, space_id, campaign_id, starts_at, duration_s, state)
                VALUES (?, ?, ?, now(), 60, 'sent')
                """).param(session).param(space).param(campaign).update();
        String payload = "{\"zones_version\":1,\"part\":1,\"parts\":1,"
                + "\"samples\":[{\"counts\":{\"cancha\":4},\"quality\":\"ok\"}]}";
        ValidationResultReceived event = new ValidationResultReceived(UUID.randomUUID(), node, session, payload, Instant.now());

        doThrow(new IllegalStateException("falla provocada")).when(store).saveCapture(any(), any(), any());
        // La excepción llega a quien publica: la ingesta no confirma el mensaje y la cola lo reentrega.
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> events.publishEvent(event))).hasMessageContaining("falla provocada");
        assertThat(parts(session)).isZero();

        doCallRealMethod().when(store).saveCapture(any(), any(), any());
        tx.executeWithoutResult(s -> events.publishEvent(event));
        tx.executeWithoutResult(s -> events.publishEvent(event));
        assertThat(parts(session)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT state FROM validation_session WHERE session_id = ?").param(session).query(String.class).single())
                .isEqualTo("captured");
    }

    private int parts(UUID session) {
        return jdbc.sql("SELECT count(*) FROM validation_session_part WHERE session_id = ?").param(session).query(Integer.class)
                .single();
    }
}
