package pe.edu.pucp.tesis.spazia.space.internal.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import tools.jackson.databind.json.JsonMapper;

/** CAMBIO-019: activación por omisión según el cerramiento y degradación sin error cuando la fuente falla. */
class WeatherServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T20:20:00Z");
    private final UUID space = UUID.randomUUID();
    private final WeatherSettingsStore store = mock(WeatherSettingsStore.class);
    private final PublicSpaceQuery spaces = mock(PublicSpaceQuery.class);

    private WeatherService service(ForecastSource source) {
        when(spaces.card(space)).thenReturn(Optional.of(
                new PublicSpaceQuery.PublicSpaceCard(space, "Losa", "slab", "America/Lima", -12.0, -77.0, 20)));
        return new WeatherService(store, spaces, source, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void sinEnabledSeActivaSoloEnAbiertosYSemicerrados() {
        JsonMapper json = new JsonMapper();
        for (String[] c : new String[][] {{"open", "true"}, {"semi_open", "true"}, {"closed", "false"}, {null, "false"}}) {
            String body = c[0] == null ? "{}" : "{\"enclosure\":\"" + c[0] + "\"}";
            WeatherSettings s = WeatherController.read(json.readTree(body), new ArrayList<>());
            assertThat(s.enabled()).as(body).isEqualTo(Boolean.parseBoolean(c[1]));
        }
        assertThat(WeatherController.read(json.readTree("{\"enclosure\":\"closed\",\"enabled\":true}"), new ArrayList<>()).enabled())
                .isTrue();
    }

    @Test
    void avisaLaPrimeraHoraFuturaLluviosaYSeDegradaSiLaFuenteFalla() {
        when(store.find(space)).thenReturn(Optional.of(
                new WeatherSettings("open", true, true, true, false, 60, "celsius", "kmh", null, null)));
        ForecastSource rainy = (lat, lon, t, w) -> List.of(
                new ForecastSource.Point(Instant.parse("2026-11-30T20:00:00Z"), 22.0, 90, 5.0, 61, 3.0),
                new ForecastSource.Point(Instant.parse("2026-11-30T21:00:00Z"), 21.0, 70, 6.0, 61, 1.0));
        SpaceWeather ok = service(rainy).weather(space);
        assertThat(ok.available()).isTrue();
        assertThat(ok.rainAlert().at()).isEqualTo(Instant.parse("2026-11-30T21:00:00Z"));

        SpaceWeather down = service((lat, lon, t, w) -> {
            throw new IOException("caída");
        }).weather(space);
        assertThat(down.enabled()).isTrue();
        assertThat(down.available()).isFalse();
        assertThat(down.hours()).isEmpty();
        assertThat(down.rainAlert()).isNull();
    }
}
