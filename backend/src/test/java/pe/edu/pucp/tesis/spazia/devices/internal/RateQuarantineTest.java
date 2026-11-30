package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** INV-15 / CP-39 / SPEC-006 R46: cuarentena y corte por tasa con el reloj de {@code received_at} (LOTE-F1-04 tarea 10). */
@SpringBootTest
class RateQuarantineTest {

    @Autowired
    MessageProcessor processor;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DeviceGateway gateway;

    private UUID node() {
        IngestFixture fx = new IngestFixture(jdbc);
        return fx.node(fx.space());
    }

    /** Evento del nodo con {@code ts} y {@code received_at} dados (milisegundos de la regla). */
    private MessageProcessor.Result send(UUID node, Instant ts, Instant receivedAt) {
        String body = """
                {"node_id":"%s","kind":"event","received_at":%d,"v":1,"msg_id":"%s","sent_at":"%s","config_version":7,
                 "reason":"on_change","code":"sensor_fault","ts":"%s","detail":{}}
                """.formatted(node, receivedAt.toEpochMilli(), IngestFixture.uuid7(), ts, ts);
        return processor.process(body, Map.of(), null);
    }

    /** {@code rate} mensajes por segundo durante {@code seconds}; devuelve cuántos se rechazaron por tasa. */
    private int burst(UUID node, Instant start, int rate, int seconds) {
        int limited = 0;
        long stepNanos = 1_000_000_000L / rate;
        for (int i = 0; i < rate * seconds; i++) {
            Instant at = start.plusNanos(stepNanos * i).truncatedTo(ChronoUnit.MILLIS);
            if (send(node, at.truncatedTo(ChronoUnit.SECONDS), at).reason() == RejectReason.RATE_LIMITED) {
                limited++;
            }
        }
        return limited;
    }

    private String state(UUID node) {
        return jdbc.sql("SELECT quarantine_state FROM node WHERE node_id = ?").param(node).query(String.class).optional().orElse(null);
    }

    private long cutAudits(UUID node) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'node.cut' AND entity_id = ? AND actor_kind = 'system'")
                .param(node).query(Long.class).single();
    }

    private long gatewayCalls(UUID node) {
        return ((InMemoryDeviceGateway) gateway).deactivated().stream().filter(node::equals).count();
    }

    @Test
    @DisplayName("R46: 6 msg/s durante 5 s ponen el nodo en quarantined y descartan el exceso; 60 s en calma lo liberan")
    void r46SixPerSecondQuarantines() {
        UUID node = node();
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        assertThat(burst(node, start, 6, 5)).isPositive();
        assertThat(state(node)).isEqualTo("quarantined");
        assertThat(gatewayCalls(node)).isZero();

        assertThat(send(node, start.plusSeconds(70), start.plusSeconds(70)).accepted()).isTrue();
        assertThat(state(node)).isNull();
    }

    @Test
    @DisplayName("R46: 600 mensajes atrasados con ts cada 60 s recibidos a 4 msg/s no disparan la cuarentena")
    void r46BacklogAtFourPerSecondStaysActive() {
        UUID node = node();
        Instant received = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant firstTs = received.minus(600, ChronoUnit.MINUTES);
        for (int i = 0; i < 600; i++) {
            assertThat(send(node, firstTs.plus(i, ChronoUnit.MINUTES), received.plusMillis(250L * i)).accepted()).isTrue();
        }
        assertThat(state(node)).isNull();
    }

    @Test
    @DisplayName("R46: la entrega desordenada no cambia el resultado: 4 msg/s barajados siguen active y 6 msg/s barajados dan quarantined")
    void r46ShuffledDeliveryDoesNotChangeOutcome() {
        Instant base = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        UUID slow = node();
        java.util.List<Integer> order = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) {
            order.add(i);
        }
        java.util.Collections.shuffle(order, new java.util.Random(11));
        for (int i : order) {
            assertThat(send(slow, base, base.plusMillis(250L * i)).accepted()).isTrue();
        }
        assertThat(state(slow)).isNull();

        UUID fast = node();
        order.clear();
        for (int i = 0; i < 30; i++) {
            order.add(i);
        }
        java.util.Collections.shuffle(order, new java.util.Random(11));
        for (int i : order) {
            send(fast, base, base.plusMillis(1000L * i / 6));
        }
        assertThat(state(fast)).isEqualTo("quarantined");
    }

    @Test
    @DisplayName("INV-15/CP-39: 120 msg/s durante 10 s cortan el nodo (1 llamada al puerto, 1 auditoría); otro nodo en la misma hora solo queda en cuarentena")
    void inv15BurstCutsAtMostOneNodePerHour() {
        // El cupo de cortes es de toda la flota: la prueba parte de un cupo lleno.
        jdbc.sql("DELETE FROM rate_bucket WHERE scope = 'node_burst' AND subject_key = 'fleet'").update();
        UUID first = node();
        UUID second = node();
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);

        burst(first, start, 120, 10);
        assertThat(state(first)).isEqualTo("cut");
        assertThat(gatewayCalls(first)).isEqualTo(1);
        assertThat(cutAudits(first)).isEqualTo(1);
        assertThat(send(first, start.plusSeconds(120), start.plusSeconds(120)).reason()).isEqualTo(RejectReason.RATE_LIMITED);

        burst(second, start.plusSeconds(20), 120, 10);
        assertThat(state(second)).isEqualTo("quarantined");
        assertThat(gatewayCalls(second)).isZero();
        assertThat(cutAudits(second)).isZero();
    }

    @Test
    @DisplayName("INV-15/CP-39: una ráfaga sostenida de 80 msg/s entregada en desorden corta el nodo")
    void shuffledSustainedBurstCutsNode() {
        jdbc.sql("DELETE FROM rate_bucket WHERE scope = 'node_burst' AND subject_key = 'fleet'").update();
        UUID node = node();
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        java.util.List<Integer> order = new java.util.ArrayList<>();
        for (int i = 0; i < 2400; i++) {
            order.add(i);
        }
        java.util.Collections.shuffle(order, new java.util.Random(11));
        for (int i : order) {
            send(node, start, start.plusNanos(12_500_000L * i).truncatedTo(ChronoUnit.MILLIS));
        }
        assertThat(state(node)).isEqualTo("cut");
        assertThat(cutAudits(node)).isEqualTo(1);
    }
}
