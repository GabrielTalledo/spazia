package pe.edu.pucp.tesis.spazia.occupancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** R23: un backfill que llega en medio de la serie recalcula el nivel de los conteos posteriores de la zona. */
@SpringBootTest
class OccupancyBackfillLevelTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    private static String count(UUID zone, Instant ts, int value) {
        return """
                {"counts":[{"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":%d,"count_low":%d,"count_high":%d,
                 "quality":"ok","skip_reason":null,"model_version":"yolo-n@1.0.0"}]}""".formatted(zone, ts, value, value, value + 1);
    }

    @Test
    @DisplayName("R23: 70, 81 y 79 dan medium en los tres; al llegar un 90 intermedio por backfill, los posteriores pasan a high")
    void intermediateBackfillRecomputesLaterLevels() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        jdbc.sql("UPDATE space SET capacity = 100 WHERE space_id = ?").param(space).update();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        NodeMessageHandler occupancy = IngestFixture.handler(handlers, "occupancy");
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.HOURS);
        int[] minutes = {0, 2, 3};
        int[] values = {70, 81, 79};
        for (int i = 0; i < values.length; i++) {
            Instant ts = t0.plus(minutes[i], ChronoUnit.MINUTES);
            NodeMessage m = fx.message(node, space, "occupancy", ts.plusSeconds(5), IngestFixture.uuid7(), ts.plusSeconds(4), "periodic",
                    count(zone, ts, values[i]));
            tx.executeWithoutResult(s -> occupancy.handle(m));
        }
        assertThat(levels(space)).containsExactly("medium", "medium", "medium");
        Instant mid = t0.plus(1, ChronoUnit.MINUTES);
        NodeMessage late = fx.message(node, space, "occupancy", mid.plusSeconds(3600), IngestFixture.uuid7(), mid.plusSeconds(3599),
                "backfill", count(zone, mid, 90));
        tx.executeWithoutResult(s -> occupancy.handle(late));
        // 90 sube a high; 81 y 79 no bajan porque siguen sobre el umbral alto menos la banda.
        assertThat(levels(space)).containsExactly("medium", "high", "high", "high");
    }

    private List<String> levels(UUID space) {
        return jdbc.sql("SELECT coalesce(level, '-') FROM occupancy_count WHERE space_id = ? ORDER BY ts").param(space)
                .query(String.class).list();
    }
}
