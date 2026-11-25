package pe.edu.pucp.tesis.spazia.telemetry.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.shared.OccupancyView;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** R19 (edad en el servidor y «sin dato» a más de 2 periodos, X-19) y R20 (series de a lo sumo 500 puntos, huecos nulos). */
@SpringBootTest
class TelemetryQueryTest {

    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final String ALWAYS_OPEN = "{\"mon\":[[\"00:00\",\"24:00\"]],\"tue\":[[\"00:00\",\"24:00\"]],"
            + "\"wed\":[[\"00:00\",\"24:00\"]],\"thu\":[[\"00:00\",\"24:00\"]],\"fri\":[[\"00:00\",\"24:00\"]],"
            + "\"sat\":[[\"00:00\",\"24:00\"]],\"sun\":[[\"00:00\",\"24:00\"]]}";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SpaceDirectory spaces;

    @Autowired
    OccupancyView occupancy;

    private TelemetryQuery query() {
        return new TelemetryQuery(jdbc, spaces, occupancy, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void state(UUID space, Instant ts) {
        jdbc.sql("INSERT INTO space_state (space_id, variable_id, value, category, ts, updated_at) VALUES (?, 1, 21.5, NULL, ?, ?)")
                .param(space).param(ReadingStore.utc(ts)).param(ReadingStore.utc(ts)).update();
    }

    private TelemetryQuery.State only(UUID space) {
        TelemetryQuery.Current c = query().current(space, spaces.profile(space).orElseThrow());
        assertThat(c.states()).hasSize(1);
        return c.states().getFirst();
    }

    @Test
    @DisplayName("R19: 2 periodos exactos muestran valor y 3 dan «sin dato» con la edad; abierto 60 s, cerrado 300 s")
    void ageAndNoDataFollowThePeriod() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID open = fx.space(1);
        jdbc.sql("UPDATE space SET opening_hours = ?::jsonb WHERE space_id = ?").param(ALWAYS_OPEN).param(open).update();
        UUID closed = fx.space(1);

        state(open, NOW.minusSeconds(120));
        assertThat(only(open).value()).isEqualTo(21.5);
        assertThat(only(open).ageSeconds()).isEqualTo(120);
        jdbc.sql("UPDATE space_state SET ts = ? WHERE space_id = ?").param(ReadingStore.utc(NOW.minusSeconds(121))).param(open).update();
        assertThat(only(open).value()).isNull();
        assertThat(only(open).stale()).isTrue();
        assertThat(only(open).ageSeconds()).isEqualTo(121);

        state(closed, NOW.minusSeconds(600));
        assertThat(only(closed).value()).isEqualTo(21.5);
        jdbc.sql("UPDATE space_state SET ts = ? WHERE space_id = ?").param(ReadingStore.utc(NOW.minusSeconds(601))).param(closed).update();
        assertThat(only(closed).value()).isNull();
    }

    @Test
    @DisplayName("X-19: una fila con reloj atrasado cuenta su edad desde ingested_at")
    void skewedRowUsesIngestedAt() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        jdbc.sql("UPDATE space SET opening_hours = ?::jsonb WHERE space_id = ?").param(ALWAYS_OPEN).param(space).update();
        Instant ts = NOW.minus(Duration.ofHours(2)).truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        state(space, ts);
        jdbc.sql("""
                INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id, ts_skewed, ingested_at)
                VALUES (?, 1, ?, 21.5, 21, 22, 10, gen_random_uuid(), gen_random_uuid(), true, ?)
                """).param(space).param(ReadingStore.utc(ts)).param(ReadingStore.utc(NOW.minusSeconds(30))).update();
        assertThat(only(space).ageSeconds()).isEqualTo(30);
        assertThat(only(space).value()).isEqualTo(21.5);
    }

    @Test
    @DisplayName("R20: 1 hora, 1 día, 1 mes, 1 año y 800 días dan a lo sumo 500 puntos con extremos; los huecos son nulos con n = 0")
    void seriesAreBoundedKeepExtremesAndGapsAreNull() {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        ZoneId lima = ZoneId.of("America/Lima");
        LocalDate first = LocalDate.ofInstant(NOW.minus(Duration.ofDays(800)), lima);
        for (int d = 0; d < 800; d++) {
            if (d % 7 == 3) {
                continue;
            }
            double mean = d == 400 ? 90.0 : 20.0 + d % 5;
            jdbc.sql("INSERT INTO reading_day (space_id, variable_id, day, sum, min, max, mean, n) VALUES (?, 1, ?, ?, ?, ?, ?, 100)")
                    .param(space).param(first.plusDays(d)).param(mean * 100).param(mean - 1).param(mean + 1).param(mean).update();
        }
        EnabledVariable temperature = spaces.enabledVariables(space).get("temperature");
        for (Duration span : new Duration[] {Duration.ofHours(1), Duration.ofDays(1), Duration.ofDays(30), Duration.ofDays(365),
                Duration.ofDays(800)}) {
            TelemetryQuery.Series s = query().series(space, temperature, lima, NOW.minus(span), NOW, null);
            assertThat(s.points()).hasSizeLessThanOrEqualTo(500);
            assertThat(s.points().getFirst().ts()).isBeforeOrEqualTo(NOW.minus(span).plus(Duration.ofDays(1)));
            assertThat(s.points().getLast().ts()).isAfter(NOW.minus(Duration.ofDays(2)));
            assertThat(s.points()).allSatisfy(p -> {
                assertThat(p.mean() == null).isEqualTo(p.n() == 0);
                assertThat(p.n() == 0).isEqualTo(p.min() == null && p.max() == null);
            });
        }
        TelemetryQuery.Series hour = query().series(space, temperature, lima, NOW.minus(Duration.ofHours(1)), NOW, null);
        assertThat(hour.granularity()).isEqualTo(TelemetryQuery.Granularity.MINUTE);
        assertThat(hour.points()).hasSize(60).allMatch(p -> p.mean() == null && p.n() == 0);
        TelemetryQuery.Series long800 = query().series(space, temperature, lima, NOW.minus(Duration.ofDays(800)), NOW, null);
        assertThat(long800.granularity()).isEqualTo(TelemetryQuery.Granularity.DAY);
        assertThat(long800.points()).anyMatch(p -> p.mean() != null && p.mean() == 90.0);
    }
}
