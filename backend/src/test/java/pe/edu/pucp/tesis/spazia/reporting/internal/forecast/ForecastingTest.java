package pe.edu.pucp.tesis.spazia.reporting.internal.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SPEC-028 R4 y R5 (FE-77): con 27 días de datos no hay pronóstico; con 28 sí. */
class ForecastingTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final LocalDate DATE = LocalDate.of(2026, 3, 30);

    @Test
    @DisplayName("27 días: no disponible y sin valores; 28 días: mediana por hora y nivel de aforo")
    void needsTwentyEightDays() {
        Forecasting.Result short27 = build(27);
        assertThat(short27.available()).isFalse();
        assertThat(short27.daysWithData()).isEqualTo(27);
        assertThat(short27.points()).isEmpty();

        Forecasting.Result enough = build(28);
        assertThat(enough.available()).isTrue();
        assertThat(enough.weekdaySamples()).isEqualTo(4);
        assertThat(enough.points()).hasSize(24);
        assertThat(enough.points().get(10).occupancy()).isEqualTo(8.0);
        assertThat(enough.points().get(10).level()).isEqualTo("high");
        assertThat(enough.points().get(11).occupancy()).isNull();
    }

    /** Un dato a las 10 h en cada uno de los {@code days} días previos. */
    private static Forecasting.Result build(int days) {
        List<Forecasting.Sample> samples = IntStream.rangeClosed(1, days)
                .mapToObj(d -> new Forecasting.Sample(DATE.minusDays(d).atTime(10, 0).atZone(LIMA).toInstant(), 8)).toList();
        return Forecasting.build(DATE, LIMA, samples, List.of(), new Forecasting.Levels(10, 0.4, 0.75));
    }
}
