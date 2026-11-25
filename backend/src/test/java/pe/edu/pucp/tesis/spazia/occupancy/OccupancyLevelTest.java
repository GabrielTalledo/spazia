package pe.edu.pucp.tesis.spazia.occupancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** RF-14 y SPEC-006 R23: nivel de ocupación con histéresis guardado en cada conteo y publicado al cambiar. */
@SpringBootTest
@Import(OccupancyLevelTest.Recorder.class)
class OccupancyLevelTest {

    static class Recorder {
        final List<OccupancyLevelChanged> seen = new ArrayList<>();

        @EventListener
        void on(OccupancyLevelChanged e) {
            seen.add(e);
        }
    }

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    @Autowired
    Recorder recorder;

    private static String count(UUID zone, Instant ts, Integer value) {
        if (value == null) {
            return """
                    {"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":null,"count_low":null,"count_high":null,
                     "quality":"skipped","skip_reason":"dark","model_version":null}""".formatted(zone, ts);
        }
        return """
                {"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":%d,"count_low":%d,"count_high":%d,
                 "quality":"ok","skip_reason":null,"model_version":"yolo-n@1.0.0"}""".formatted(zone, ts, value, value, value + 1);
    }

    @Test
    @DisplayName("R23/RF-14: 0,79-0,81-0,79-0,86 de la capacidad da un solo cambio a high; vuelve solo bajo 0,75; skipped deja nivel nulo")
    void hysteresisChangesOnceAndSkippedHasNoLevel() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        jdbc.sql("UPDATE space SET capacity = 100 WHERE space_id = ?").param(space).update();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        NodeMessageHandler occupancy = IngestFixture.handler(handlers, "occupancy");
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.HOURS);
        Integer[] values = {79, 81, 79, 86, 80, 76, null, 74};
        for (int i = 0; i < values.length; i++) {
            Instant ts = t0.plus(i, ChronoUnit.MINUTES);
            NodeMessage m = fx.message(node, space, "occupancy", ts.plusSeconds(5), IngestFixture.uuid7(), ts.plusSeconds(4),
                    "periodic", "{\"counts\":[" + count(zone, ts, values[i]) + "]}");
            tx.executeWithoutResult(s -> occupancy.handle(m));
        }
        List<String> levels = jdbc.sql("SELECT coalesce(level, '-') FROM occupancy_count WHERE space_id = ? ORDER BY ts")
                .param(space).query(String.class).list();
        assertThat(levels).containsExactly("medium", "medium", "medium", "high", "high", "high", "-", "medium");
        List<OccupancyLevelChanged> mine = recorder.seen.stream().filter(e -> e.spaceId().equals(space)).toList();
        assertThat(mine).extracting(OccupancyLevelChanged::previous, OccupancyLevelChanged::level)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("medium", "high"), org.assertj.core.groups.Tuple.tuple("high", "medium"));
    }
}
