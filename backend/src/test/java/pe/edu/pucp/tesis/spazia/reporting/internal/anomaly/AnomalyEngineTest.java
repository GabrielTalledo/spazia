package pe.edu.pucp.tesis.spazia.reporting.internal.anomaly;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies.Rule;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/** SPEC-028 R1 y R2 (FE-78): tres anomalías sembradas, una por regla, en 7 días sintéticos; ninguna falsa. */
class AnomalyEngineTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Instant START = ZonedDateTime.of(2026, 3, 2, 0, 0, 0, 0, LIMA).toInstant();
    private static final int WEEK = 7 * 24 * 60;
    private static final int HUMIDITY_AT = 2000;
    private static final int JUMP_AT = 4000;
    private static final Instant UV_AT = START.plus(5, ChronoUnit.DAYS).plus(12 * 60 + 30, ChronoUnit.MINUTES);

    @Test
    @DisplayName("valor imposible, salto brusco y desvío de la mediana: 3 episodios y 0 falsos, cada uno con regla y referencia")
    void threeSeededNoFalse() {
        var humidity = detect(variable("relative_humidity", 0, 100),
                series(i -> i >= HUMIDITY_AT && i < HUMIDITY_AT + 3 ? 140.0 : 60.0 + i % 3), List.of());
        var temperature = detect(variable("temperature", -10, 50), series(i -> i < JUMP_AT ? 20.0 : 28.0), List.of());
        int uvAt = (int) ChronoUnit.MINUTES.between(START, UV_AT);
        // Sin los minutos vecinos, el 9 no es además un salto.
        var uvSeries = series(i -> Math.abs(i - uvAt) == 1 ? null : i == uvAt ? 9.0 : 2.0);
        // Cuatro semanas previas en la misma hora: mediana 2 y MAD 0,4.
        List<Minute> baseline = new ArrayList<>();
        for (int week = 1; week <= 4; week++) {
            double value = week % 2 == 0 ? 2.4 : 1.6;
            baseline.add(new Minute(UV_AT.minus(7L * week, ChronoUnit.DAYS), value, value, value));
        }
        var uv = detect(variable("uv_index", 0, 16), uvSeries, baseline);

        assertThat(humidity).singleElement().satisfies(e -> {
            assertThat(e.rule()).isEqualTo(Rule.IMPOSSIBLE_VALUE);
            assertThat(e.observed()).isEqualTo(140.0);
            assertThat(e.reference()).isEqualTo(100.0);
            assertThat(e.minutes()).isEqualTo(3);
        });
        assertThat(temperature).singleElement().satisfies(e -> {
            assertThat(e.rule()).isEqualTo(Rule.ABRUPT_JUMP);
            assertThat(e.observed()).isEqualTo(28.0);
            assertThat(e.reference()).isEqualTo(20.0);
        });
        assertThat(uv).singleElement().satisfies(e -> {
            assertThat(e.rule()).isEqualTo(Rule.HOUR_OF_WEEK_DEVIATION);
            assertThat(e.observed()).isEqualTo(9.0);
            assertThat(e.reference()).isEqualTo(2.0);
            assertThat(e.baselineDays()).isEqualTo(4);
        });
    }

    @Test
    @DisplayName("las tres anomalías en una sola serie dan 3 episodios: el pico de IUV que es salto y desvío a la vez cuenta una vez")
    void oneSeriesThreeEpisodesNoDoubleCount() {
        int uvAt = (int) ChronoUnit.MINUTES.between(START, UV_AT);
        // Con los minutos vecinos presentes, el 9 entre dos 2 también incumple la regla del salto.
        var all = detect(variable("uv_index", 0, 16), series(i -> {
            if (i >= HUMIDITY_AT && i < HUMIDITY_AT + 3) {
                return 20.0;
            }
            if (i >= JUMP_AT && i <= JUMP_AT + 8) {
                return 6.0 - 0.5 * (i - JUMP_AT);
            }
            return i == uvAt ? 9.0 : 2.0;
        }), uvBaseline());

        assertThat(all).extracting(AnomalyEngine.Episode::rule)
                .containsExactly(Rule.IMPOSSIBLE_VALUE, Rule.ABRUPT_JUMP, Rule.HOUR_OF_WEEK_DEVIATION);
        assertThat(all.get(1).observed()).isEqualTo(6.0);
        assertThat(all.get(2)).satisfies(e -> {
            assertThat(e.start()).isEqualTo(UV_AT);
            assertThat(e.observed()).isEqualTo(9.0);
            assertThat(e.reference()).isEqualTo(2.0);
        });
    }

    /** Cuatro semanas previas en la hora del IUV sembrado: mediana 2 y MAD 0,4. */
    private static List<Minute> uvBaseline() {
        List<Minute> baseline = new ArrayList<>();
        for (int week = 1; week <= 4; week++) {
            double value = week % 2 == 0 ? 2.4 : 1.6;
            baseline.add(new Minute(UV_AT.minus(7L * week, ChronoUnit.DAYS), value, value, value));
        }
        return baseline;
    }

    private static List<AnomalyEngine.Episode> detect(EnabledVariable variable, List<Minute> series, List<Minute> baseline) {
        return AnomalyEngine.detect(series, baseline, variable, LIMA, START, 3.5);
    }

    private static EnabledVariable variable(String code, double min, double max) {
        return new EnabledVariable((short) 1, code, min, max);
    }

    /** Una media por minuto; un valor nulo es un minuto sin datos. */
    private static List<Minute> series(IntFunction<Double> value) {
        List<Minute> out = new ArrayList<>(WEEK);
        for (int i = 0; i < WEEK; i++) {
            Double v = value.apply(i);
            if (v != null) {
                out.add(new Minute(START.plus(i, ChronoUnit.MINUTES), v, v, v));
            }
        }
        return out;
    }
}
