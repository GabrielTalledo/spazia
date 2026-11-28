package pe.edu.pucp.tesis.spazia.occupancy.api.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** T-06 (02 §7.1, «¿A qué hora suele estar más lleno?»): la ocupación de la hora es la del espacio, suma de sus zonas. */
@SpringBootTest
class PeakHoursZoneSumTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    OccupancyQuery query;

    @Test
    @DisplayName("Dos zonas con 3 y 5 personas en la misma hora dan una ocupación media de 8, no de 4")
    void meanOccupancyAddsZonesOfTheSameHour() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        Instant hour = Instant.parse("2026-11-20T15:00:00Z");
        UUID north = fx.zone(space);
        UUID south = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'S', 1, '[]'::jsonb, true)")
                .param(south).param(space).update();
        for (Object[] row : new Object[][] {{north, 3.0}, {south, 5.0}}) {
            jdbc.sql("INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected) VALUES (?, ?, ?, ?, 9, 60, 60)")
                    .param(space).param(row[0]).param(Timestamp.from(hour)).param(row[1]).update();
        }

        var peaks = query.peakHours(space, hour.minusSeconds(3600), hour.plusSeconds(3600), ZoneId.of("America/Lima"));

        assertThat(peaks).singleElement().satisfies(p -> {
            assertThat(p.meanOccupancy()).isEqualTo(8.0);
            assertThat(p.hour()).isEqualTo(10);
            assertThat(p.n()).isOne();
        });
    }
}
