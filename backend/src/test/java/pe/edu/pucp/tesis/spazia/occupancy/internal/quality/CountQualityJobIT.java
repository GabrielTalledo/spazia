package pe.edu.pucp.tesis.spazia.occupancy.internal.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pe.edu.pucp.tesis.spazia.devices.ModelDeployments;
import pe.edu.pucp.tesis.spazia.occupancy.DriftSuspected;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/**
 * FE-70 (SPEC-024 R13 y R14, INV-03): siete días con la confianza 0,15 por debajo de la referencia dan un solo aviso de deriva por
 * episodio, y un día sin confianza queda como «sin dato» (nulo), nunca 0. El modelo activo se sustituye: aquí se prueba occupancy.
 */
@SpringBootTest
@RecordApplicationEvents
class CountQualityJobIT {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    CountQualityJob job;
    @Autowired
    ApplicationEvents events;
    @MockitoBean
    ModelDeployments deployments;

    UUID space;
    UUID zone;
    UUID node;
    LocalDate today;

    @BeforeEach
    void setUp() {
        IngestFixture fx = new IngestFixture(jdbc);
        space = fx.space(1);
        zone = fx.zone(space);
        node = fx.node(space);
        today = LocalDate.now(CountQualityJob.LIMA);
        var activated = today.minusDays(15).atStartOfDay(CountQualityJob.LIMA).toInstant();
        when(deployments.activeModel(any())).thenReturn(Optional.of(new ModelDeployments.ActiveModel(node, UUID.randomUUID(), "personas",
                "1.0.0", activated)));
    }

    private void count(LocalDate day, String quality, Float confidence) {
        jdbc.sql("""
                INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id, confidence)
                VALUES (?, ?, ?, ?, ?, 1, 1, ?, gen_random_uuid(), ?)
                """).param(space).param(zone).param(day.atTime(LocalTime.NOON).atZone(CountQualityJob.LIMA).toOffsetDateTime()
                        .withOffsetSameInstant(ZoneOffset.UTC)).param("skipped".equals(quality) ? null : 3).param(quality).param(node)
                .param(confidence).update();
    }

    @Test
    @DisplayName("R13: siete días con −0,15 de confianza dan un solo drift_suspected; R14: sin confianza el día queda nulo, no 0")
    void driftOncePerEpisodeAndNullIsNoData() {
        for (int k = 14; k >= 1; k--) {
            count(today.minusDays(k), "ok", k >= 8 ? 0.80f : 0.65f);
            job.computeDay(today.minusDays(k));
        }
        assertThat(events.stream(DriftSuspected.class).filter(e -> e.nodeId().equals(node)).count()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM count_quality_day WHERE node_id = ? AND drift_suspected").param(node)
                .query(Integer.class).single()).isPositive();
        // El suceso lo escribe devices en su tabla, dentro de la misma transacción del aviso.
        assertThat(jdbc.sql("SELECT count(*) FROM node_event WHERE node_id = ? AND kind = 'drift_suspected'").param(node)
                .query(Integer.class).single()).isEqualTo(1);

        count(today, "skipped", null);
        job.computeDay(today);
        var row = jdbc.sql("SELECT samples, mean_confidence FROM count_quality_day WHERE zone_id = ? AND day = ?").param(zone).param(today)
                .query((rs, i) -> new Object[] {rs.getInt(1), rs.getObject(2)}).single();
        assertThat(row[0]).isEqualTo(1);
        assertThat(row[1]).isNull();
    }
}
