package pe.edu.pucp.tesis.spazia.reporting.internal.patterns;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Ranges.Granularity;

/** FE-76 y D-17: granularidad automática del rango y patrones que advierten cuando no alcanzan los días mínimos. */
class PatternServiceTest {

    private static final Instant T0 = Instant.parse("2026-01-05T00:00:00Z");

    @Test
    @DisplayName("Granularidad automática: minuto hasta 48 h, hora hasta 31 días, día después; la pedida solo engruesa")
    void automaticGranularity() {
        assertThat(Ranges.choose(T0, T0.plus(48, ChronoUnit.HOURS), null)).isEqualTo(Granularity.MINUTE);
        assertThat(Ranges.choose(T0, T0.plus(49, ChronoUnit.HOURS), null)).isEqualTo(Granularity.HOUR);
        assertThat(Ranges.choose(T0, T0.plus(31, ChronoUnit.DAYS), null)).isEqualTo(Granularity.HOUR);
        assertThat(Ranges.choose(T0, T0.plus(32, ChronoUnit.DAYS), null)).isEqualTo(Granularity.DAY);
        assertThat(Ranges.choose(T0, T0.plus(1, ChronoUnit.HOURS), Granularity.DAY)).isEqualTo(Granularity.DAY);
        assertThat(Ranges.choose(T0, T0.plus(60, ChronoUnit.DAYS), Granularity.MINUTE)).isEqualTo(Granularity.DAY);
        assertThat(PatternService.effective(PatternService.Kind.HOURLY_PROFILE, T0, T0.plus(60, ChronoUnit.DAYS), null))
                .isEqualTo(Granularity.HOUR);
    }

    @Test
    @DisplayName("Con 3 días de datos el perfil horario no es suficiente: muestra sus celdas y pide 7 días")
    void insufficientDaysAreFlagged() {
        List<PatternService.Sample> samples = new ArrayList<>();
        for (int d = 0; d < 3; d++) {
            for (int h = 8; h < 18; h++) {
                samples.add(new PatternService.Sample(T0.plus(d, ChronoUnit.DAYS).plus(h, ChronoUnit.HOURS), h + d));
            }
        }
        PatternService.Pattern p = PatternService.build(PatternService.Kind.HOURLY_PROFILE, Granularity.HOUR, ZoneOffset.UTC, samples);
        assertThat(p.daysWithData()).isEqualTo(3);
        assertThat(p.minDays()).isEqualTo(7);
        assertThat(p.sufficient()).isFalse();
        assertThat(p.cells()).hasSize(24);
        PatternService.Cell nine = p.cells().get(9);
        assertThat(nine.n()).isEqualTo(3);
        assertThat(nine.p50()).isEqualTo(10.0);
        assertThat(p.cells().get(3).p50()).isNull();
    }
}
