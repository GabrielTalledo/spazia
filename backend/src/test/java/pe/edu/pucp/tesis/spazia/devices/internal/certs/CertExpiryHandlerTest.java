package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pe.edu.pucp.tesis.spazia.devices.CertificateExpiring;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SPEC-023 R16 (SD-09, FE-54): un solo aviso por umbral y nodo aunque la tarea se repita. */
@SpringBootTest
@RecordApplicationEvents
class CertExpiryHandlerTest {

    @Autowired
    CertExpiryHandler handler;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ApplicationEvents events;

    @Test
    @DisplayName("R16: certificado a 29 días, dos ejecuciones, un aviso de 30; al quedar 6 días, otro de 7")
    void oneNoticePerThreshold() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID node = fx.node(fx.space(1));
        expiresIn(node, 29);
        run();
        run();
        assertThat(events.stream(CertificateExpiring.class).filter(e -> e.nodeId().equals(node)).map(CertificateExpiring::thresholdDays))
                .containsExactly(30);
        // Ya a 6 días: se cruza el umbral siguiente y se avisa una sola vez.
        expiresIn(node, 6);
        run();
        run();
        assertThat(events.stream(CertificateExpiring.class).filter(e -> e.nodeId().equals(node)).map(CertificateExpiring::thresholdDays))
                .containsExactly(30, 7);
    }

    private void expiresIn(UUID node, int days) {
        jdbc.sql("UPDATE node SET cert_not_after = ? WHERE node_id = ?")
                .params(Instant.now().plus(days, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).atOffset(ZoneOffset.UTC), node).update();
    }

    private void run() throws Exception {
        handler.run(new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), Instant.now(), 1, ZoneId.of("America/Lima"), Map.of()));
    }
}
