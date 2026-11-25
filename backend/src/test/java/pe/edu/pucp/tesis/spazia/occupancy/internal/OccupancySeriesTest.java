package pe.edu.pucp.tesis.spazia.occupancy.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** RF-08 y R20 sobre la serie de ocupación: a lo sumo 500 puntos, extremos presentes y huecos nulos, nunca 0 (INV-03). */
@SpringBootTest
class OccupancySeriesTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    OccupancyQuery query;

    @Test
    @DisplayName("R20: rangos de 1 hora, 1 día, 1 mes y 2 años dan a lo sumo 500 puntos con extremos; los huecos son nulos")
    void seriesAreBoundedKeepExtremesAndGapsAreNull() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        ZoneId lima = ZoneId.of("America/Lima");
        Instant to = Instant.parse("2026-11-25T12:00:00Z");
        LocalDate firstDay = LocalDate.ofInstant(to.minus(Duration.ofDays(730)), lima);
        for (int d = 0; d < 700; d++) {
            if (d % 7 == 3) {
                continue;
            }
            jdbc.sql("INSERT INTO occupancy_day (space_id, zone_id, day, mean, max, peak_hour, n_valid, n_expected) "
                    + "VALUES (?, ?, ?, ?, ?, 12, 100, 100)").param(space).param(zone).param(firstDay.plusDays(d))
                    .param(d == 350 ? 500.0 : (double) (d % 40)).param(d == 350 ? 900 : 40).update();
        }
        for (Duration span : new Duration[] {Duration.ofHours(1), Duration.ofDays(1), Duration.ofDays(30), Duration.ofDays(730)}) {
            OccupancyQuery.Series s = query.series(space, zone, to.minus(span), to, null);
            assertThat(s.points()).hasSizeLessThanOrEqualTo(500);
            assertThat(s.points().getFirst().ts()).isBeforeOrEqualTo(to.minus(span).plus(Duration.ofDays(1)));
            assertThat(s.points()).allSatisfy(p -> {
                assertThat(p.mean() == null).isEqualTo(p.max() == null);
                if (p.mean() == null) {
                    assertThat(p.nValid()).isZero();
                }
            });
        }
        OccupancyQuery.Series minute = query.series(space, zone, to.minus(Duration.ofHours(1)), to, null);
        assertThat(minute.granularity()).isEqualTo(OccupancyQuery.Granularity.MINUTE);
        assertThat(minute.points()).hasSize(60).allMatch(p -> p.mean() == null && p.nValid() == 0);
        OccupancyQuery.Series years = query.series(space, zone, to.minus(Duration.ofDays(730)), to, null);
        assertThat(years.granularity()).isEqualTo(OccupancyQuery.Granularity.DAY);
        assertThat(years.points()).anyMatch(p -> p.max() != null && p.max() == 900);
    }
}
