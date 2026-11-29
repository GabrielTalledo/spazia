package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pe.edu.pucp.tesis.spazia.devices.NodeQuarantineChanged;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SPEC-027 R17 / CP-39: la entrada y la salida de cuarentena dejan auditoría con actor y motivo, evento y métrica activa. */
@SpringBootTest
@RecordApplicationEvents
class QuarantineLedgerTest {

    @Autowired
    MessageProcessor processor;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MeterRegistry meters;

    @Autowired
    ApplicationEvents events;

    private MessageProcessor.Result send(UUID node, Instant ts, Instant receivedAt) {
        String body = """
                {"node_id":"%s","kind":"event","received_at":%d,"v":1,"msg_id":"%s","sent_at":"%s","config_version":7,
                 "reason":"on_change","code":"sensor_fault","ts":"%s","detail":{}}
                """.formatted(node, receivedAt.toEpochMilli(), IngestFixture.uuid7(), ts, ts);
        return processor.process(body, Map.of(), null);
    }

    private long audits(UUID node, String action) {
        return jdbc.sql("""
                SELECT count(*) FROM audit_log WHERE action = ? AND entity_id = ? AND actor_kind = 'system'
                   AND detail ->> 'reason' IS NOT NULL AND detail ->> 'state' = 'quarantined'
                """).param(action).param(node).query(Long.class).single();
    }

    @Test
    @DisplayName("R17: 6 msg/s durante 5 s → 1 auditoría de entrada, evento y métrica > 0; la calma → 1 auditoría de salida")
    void quarantineTransitionsAreAudited() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID node = fx.node(fx.space());
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        for (int i = 0; i < 30; i++) {
            Instant at = start.plusMillis(1000L * i / 6);
            send(node, at.truncatedTo(ChronoUnit.SECONDS), at);
        }

        assertThat(jdbc.sql("SELECT quarantine_state FROM node WHERE node_id = ?").param(node).query(String.class).single())
                .isEqualTo("quarantined");
        assertThat(audits(node, "node.quarantine_entered")).isEqualTo(1);
        assertThat(meters.get("devices.quarantine.active").gauge().value()).isPositive();
        assertThat(events.stream(NodeQuarantineChanged.class).filter(e -> e.nodeId().equals(node)))
                .singleElement().satisfies(e -> {
                    assertThat(e.entered()).isTrue();
                    assertThat(e.actor()).isEqualTo("system");
                });

        assertThat(send(node, start.plusSeconds(70), start.plusSeconds(70)).accepted()).isTrue();
        assertThat(audits(node, "node.quarantine_left")).isEqualTo(1);
        assertThat(events.stream(NodeQuarantineChanged.class).filter(e -> e.nodeId().equals(node) && !e.entered())).hasSize(1);
    }
}
