package pe.edu.pucp.tesis.spazia.devices.internal.health;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.shared.metrics.PlatformHealthService;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** N-F6-2: la salud de la plataforma trae nodos en línea y totales del núcleo, con el criterio de la salud de la flota (FE-92). */
@SpringBootTest
class FleetPlatformSignalsTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FleetHealthQuery fleet;

    @Autowired
    PlatformHealthService health;

    @Test
    @DisplayName("N-F6-2: nodes_online y nodes_total dejan de ser nulos y suman el nodo nuevo como en la salud de la flota")
    void platformHealthCountsNodesLikeFleetHealth() {
        long totalBefore = health.snapshot().metrics().get("nodes_total").longValue();
        long onlineBefore = health.snapshot().metrics().get("nodes_online").longValue();

        IngestFixture fx = new IngestFixture(jdbc);
        UUID online = fx.node(fx.space());
        UUID silent = fx.node(fx.space());
        jdbc.sql("UPDATE node SET last_seen_at = now() WHERE node_id = ?").param(online).update();
        jdbc.sql("UPDATE node SET last_seen_at = now() - interval '1 hour' WHERE node_id = ?").param(silent).update();

        var values = health.snapshot().metrics();
        assertThat(values.get("nodes_total").longValue()).isEqualTo(totalBefore + 2);
        assertThat(values.get("nodes_online").longValue()).isEqualTo(onlineBefore + 1);
        FleetHealthQuery.Counts fleetTotal = fleet.report(s -> true, true).total();
        assertThat(values.get("nodes_online").longValue()).isEqualTo(fleetTotal.online());
        assertThat(values.get("outbox_pending")).isNull();
    }
}
