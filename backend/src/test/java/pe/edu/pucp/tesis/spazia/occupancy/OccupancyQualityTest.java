package pe.edu.pucp.tesis.spazia.occupancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.shared.OccupancyView;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SPEC-008 R5: la ocupación vigente informa la peor calidad entre las últimas capturas de las zonas; sin captura no hay calidad. */
@SpringBootTest
class OccupancyQualityTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    OccupancyView view;

    private void count(UUID space, UUID zone, UUID node, Integer count, String quality) {
        jdbc.sql("""
                INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id)
                VALUES (:s, :z, now() - interval '1 minute', :c, :q, 1, 1, :n, gen_random_uuid())
                """).param("s", space).param("z", zone).param("c", count).param("q", quality).param("n", node).update();
    }

    private UUID zone(UUID space, String name) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, ?, 1, '[]'::jsonb, true)")
                .param(id).param(space).param(name).update();
        return id;
    }

    @Test
    @DisplayName("R5: con zonas ok y low_confidence la calidad es low_confidence; con una zona en error, error; sin capturas no hay calidad")
    void worstQualityOfLatestCaptures() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        assertThat(view.latest(space)).isEmpty();
        UUID node = fx.node(space);
        count(space, zone(space, "A"), node, 4, "ok");
        assertThat(view.latest(space).orElseThrow().quality()).isEqualTo("ok");
        count(space, zone(space, "B"), node, 6, "low_confidence");
        assertThat(view.latest(space).orElseThrow().quality()).isEqualTo("low_confidence");
        count(space, zone(space, "C"), node, null, "error");
        assertThat(view.latest(space).orElseThrow().quality()).isEqualTo("error");
    }
}
