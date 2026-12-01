package pe.edu.pucp.tesis.spazia.assistant.internal.visit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import pe.edu.pucp.tesis.spazia.assistant.api.CurrentNotices;
import pe.edu.pucp.tesis.spazia.booking.api.query.BookingQuery;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.space.OpeningHours;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import pe.edu.pucp.tesis.spazia.space.SpaceWeatherQuery;
import pe.edu.pucp.tesis.spazia.telemetry.ComfortIndex.Level;

/** CAMBIO-020: la visita usa las mismas condiciones vigentes que el mapa, también en un espacio cerrado. */
class VisitFactsReaderTest {

    private static final Instant NOW = Instant.parse("2026-07-01T17:00:00Z");

    private final UUID spaceId = UUID.randomUUID();
    private final LiveStateSource live = mock(LiveStateSource.class);
    private final SpaceDirectory spaces = mock(SpaceDirectory.class);
    private final SpaceWeatherQuery weather = mock(SpaceWeatherQuery.class);

    @SuppressWarnings("unchecked")
    private VisitFacts read(Map<String, Object> state, SpaceWeather forecast) {
        when(spaces.profile(spaceId)).thenReturn(Optional.of(
                new SpaceProfile(60, 0.4, 0.8, 0.05, ZoneId.of("America/Lima"), new OpeningHours(Map.of()))));
        when(live.current(spaceId)).thenReturn(Optional.of(state));
        when(weather.weather(spaceId)).thenReturn(forecast);
        return new VisitFactsReader(live, spaces, weather, mock(BookingQuery.class),
                (ObjectProvider<CurrentNotices>) mock(ObjectProvider.class)).read(spaceId, NOW);
    }

    private static SpaceWeather noForecast(String enclosure) {
        return new SpaceWeather(false, false, enclosure, false, false, false, "celsius", "kmh", null, List.of(), null, null, null);
    }

    private static SpaceWeather forecast(String unit, double temperature, double uv) {
        return new SpaceWeather(true, true, "open", true, true, false, unit, "kmh", null,
                List.of(new SpaceWeather.Hour(NOW, temperature, 0, null, null)), uv, NOW, null);
    }

    /** Como en {@code /current}: una variable vencida llega sin valor. */
    private static Map<String, Object> variable(String code, Double value) {
        return value == null ? Map.of("code", code, "stale", true) : Map.of("code", code, "value", value, "stale", false);
    }

    @Test
    void unEspacioCerradoUsaLaTemperaturaYLaHumedadMedidasPeroNoElUv() {
        VisitFacts facts = read(Map.of("variables", List.of(variable("temperature", 30.0), variable("relative_humidity", 75.0),
                variable("uv_index", 6.0))), noForecast("closed"));

        assertThat(facts.temperature()).isEqualTo(30.0);
        assertThat(facts.temperatureUnit()).isEqualTo("°C");
        assertThat(facts.heat()).isEqualTo(Level.HIGH);
        assertThat(facts.humid()).isTrue();
        assertThat(facts.uvIndex()).isNull();
    }

    @Test
    void unaMedicionVencidaNoSeUsaYSinOcupacionNoSeEntregaElAforo() {
        VisitFacts facts = read(Map.of("variables", List.of(variable("temperature", null), variable("uv_index", null)),
                "occupancy", Map.of("quality", "no_data")), noForecast("open"));

        assertThat(facts.temperature()).isNull();
        assertThat(facts.uvIndex()).isNull();
        assertThat(facts.people()).isNull();
        assertThat(facts.forModel()).doesNotContainValue(60);
    }

    @Test
    void sinMedicionValeElPronosticoYElCalorSeCalculaEnGradosCelsius() {
        VisitFacts facts = read(Map.of("variables", List.of(variable("relative_humidity", 90.0))), forecast("fahrenheit", 95.0, 4.0));

        assertThat(facts.temperature()).isEqualTo(95.0);
        assertThat(facts.temperatureUnit()).isEqualTo("°F");
        assertThat(facts.heat()).isEqualTo(Level.HIGH);
        assertThat(facts.humid()).isFalse();
        assertThat(facts.uvIndex()).isEqualTo(4.0);
    }

    @Test
    void laMedicionDelEspacioMandaSobreElPronostico() {
        VisitFacts facts = read(Map.of("variables", List.of(variable("temperature", 22.0), variable("uv_index", 2.0)),
                "occupancy", Map.of("count", 6, "level", "low")), forecast("fahrenheit", 95.0, 9.0));

        assertThat(facts.temperature()).isEqualTo(22.0);
        assertThat(facts.temperatureUnit()).isEqualTo("°C");
        assertThat(facts.uvIndex()).isEqualTo(2.0);
        assertThat(facts.people()).isEqualTo(6);
        assertThat(facts.occupancyLevel()).isEqualTo("low");
    }
}
