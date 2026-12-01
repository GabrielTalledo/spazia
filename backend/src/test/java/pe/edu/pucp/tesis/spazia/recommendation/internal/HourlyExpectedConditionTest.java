package pe.edu.pucp.tesis.spazia.recommendation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.booking.CurrentCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.space.EnabledVariable;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import pe.edu.pucp.tesis.spazia.space.SpaceWeatherQuery;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;

/** CAMBIO-021: cada variable por separado, con su propio mínimo de historial, y «Ahora» sin datos vencidos. */
class HourlyExpectedConditionTest {

    private static final Instant NOW = Instant.parse("2026-07-01T17:00:00Z");

    private final UUID spaceId = UUID.randomUUID();
    private final ReadingsView readings = mock(ReadingsView.class);
    private final SpaceDirectory spaces = mock(SpaceDirectory.class);
    private final SpaceWeatherQuery weather = mock(SpaceWeatherQuery.class);
    private final LiveStateSource live = mock(LiveStateSource.class);

    private HourlyExpectedCondition source(String enclosure) {
        var variable = mock(EnabledVariable.class);
        when(spaces.timezone(spaceId)).thenReturn(ZoneId.of("UTC"));
        when(spaces.enabledVariables(spaceId))
                .thenReturn(Map.of("uv_index", variable, "temperature", variable, "relative_humidity", variable));
        when(weather.weather(spaceId)).thenReturn(new SpaceWeather(false, false, enclosure, false, false, false, "celsius", "kmh",
                null, List.of(), null, null, null));
        return new HourlyExpectedCondition(readings, spaces, weather, live, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void profile(String code, int days, double mean) {
        when(readings.hourlyProfile(eq(spaceId), eq(code), any(), any()))
                .thenReturn(new ReadingsView.HourlyProfile(Map.of(17, mean), days));
    }

    @Test
    void cadaVariableExigeSuHistorialYSoloEsasEntranEnElConjunto() {
        profile("uv_index", 10, 11.0);
        profile("temperature", 35, 22.0);
        profile("relative_humidity", 35, 80.0);

        ExpectedCondition e = source("open").expected(spaceId, NOW, NOW.plusSeconds(3600));

        assertThat(e.level()).isEqualTo("low");
        assertThat(e.weeksOfData()).isEqualTo(5);
        assertThat(e.variables()).extracting(v -> v.variable() + ":" + v.level() + ":" + v.category() + ":" + v.basis())
                .containsExactly("uv_index:null:null:insufficient_data", "temperature:low:null:hourly_profile",
                        "relative_humidity:moderate:humid:hourly_profile");
    }

    @Test
    void ahoraOmiteElUvEnUnEspacioCerradoYNoMuestraDatosVencidos() {
        when(live.current(spaceId)).thenReturn(Optional.of(Map.of("variables", List.of(
                Map.of("code", "temperature", "value", 24.0, "stale", false, "ts", NOW.toString()),
                Map.of("code", "relative_humidity", "stale", true, "ts", NOW.toString())))));

        List<CurrentCondition> current = source("closed").current(spaceId);

        assertThat(current).containsExactly(new CurrentCondition("temperature", 24.0, "low", null, NOW),
                new CurrentCondition("relative_humidity", null, null, null, null));
    }
}
