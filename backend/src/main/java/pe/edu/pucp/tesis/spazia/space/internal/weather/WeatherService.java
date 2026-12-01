package pe.edu.pucp.tesis.spazia.space.internal.weather;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import pe.edu.pucp.tesis.spazia.space.SpaceWeatherQuery;

/**
 * Pronóstico por espacio (CAMBIO-019): solo consulta la fuente si el espacio lo tiene activo y tiene posición (centro del contorno
 * o, sin contorno, la ubicación guardada). Las respuestas se guardan en memoria 45 minutos y las fallas 5, para respetar los límites
 * de uso de la fuente; ante una falla la vista se degrada sin error.
 */
@Service
class WeatherService implements SpaceWeatherQuery {

    static final String ATTRIBUTION = "Datos: Open-Meteo.com (CC BY 4.0)";
    private static final Duration FRESH = Duration.ofMinutes(45);
    private static final Duration RETRY = Duration.ofMinutes(5);
    private static final int HOURS = 24;
    private static final Logger LOG = LoggerFactory.getLogger(WeatherService.class);

    /** {@code points} vacío: la fuente falló. */
    private record Cached(Instant fetchedAt, List<ForecastSource.Point> points) {
    }

    private final WeatherSettingsStore store;
    private final PublicSpaceQuery spaces;
    private final ForecastSource source;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    WeatherService(WeatherSettingsStore store, PublicSpaceQuery spaces, ForecastSource source, Clock clock) {
        this.store = store;
        this.spaces = spaces;
        this.source = source;
        this.clock = clock;
    }

    @Override
    public SpaceWeather weather(UUID spaceId) {
        WeatherSettings s = store.find(spaceId).orElse(WeatherSettings.NONE);
        double[] at = s.enabled() ? position(spaceId, s) : null;
        if (at == null) {
            return unavailable(s);
        }
        Instant now = clock.instant();
        Cached forecast = forecast(at, s, now);
        Instant currentHour = now.truncatedTo(ChronoUnit.HOURS);
        List<ForecastSource.Point> next = forecast.points().stream().filter(p -> !p.at().isBefore(currentHour)).limit(HOURS).toList();
        if (next.isEmpty()) {
            return unavailable(s);
        }
        SpaceWeather.RainAlert alert = !s.showRain() ? null : next.stream()
                .filter(p -> p.at().isAfter(now) && p.rainProbability() != null && p.rainProbability() >= s.rainThresholdPercent())
                .findFirst().map(p -> new SpaceWeather.RainAlert(p.at(), p.rainProbability())).orElse(null);
        List<SpaceWeather.Hour> hours = next.stream()
                .map(p -> new SpaceWeather.Hour(p.at(), p.temperature(), p.rainProbability(), p.windSpeed(), p.weatherCode())).toList();
        return new SpaceWeather(true, true, s.enclosure(), s.showRain(), s.showTemperature(), s.showWind(), s.temperatureUnit(),
                s.windUnit(), alert, hours, next.get(0).uvIndex(), forecast.fetchedAt(), ATTRIBUTION);
    }

    /** Posición {@code [latitud, longitud]}: el centro del contorno manda sobre la ubicación escrita a mano. */
    private double[] position(UUID spaceId, WeatherSettings s) {
        var card = spaces.card(spaceId).orElse(null);
        if (card != null && card.latitude() != null && card.longitude() != null) {
            return new double[] {card.latitude(), card.longitude()};
        }
        return s.latitude() != null && s.longitude() != null ? new double[] {s.latitude(), s.longitude()} : null;
    }

    private Cached forecast(double[] at, WeatherSettings s, Instant now) {
        String key = Math.round(at[0] * 100) + "|" + Math.round(at[1] * 100) + "|" + s.temperatureUnit() + "|" + s.windUnit();
        Cached hit = cache.get(key);
        if (hit != null && Duration.between(hit.fetchedAt(), now).compareTo(hit.points().isEmpty() ? RETRY : FRESH) < 0) {
            return hit;
        }
        List<ForecastSource.Point> points;
        try {
            points = source.hourly(at[0], at[1], s.temperatureUnit(), s.windUnit());
        } catch (IOException e) {
            LOG.warn("La fuente del pronóstico no respondió ({})", e.getMessage());
            points = List.of();
        }
        Cached fresh = new Cached(now, points);
        cache.put(key, fresh);
        return fresh;
    }

    private static SpaceWeather unavailable(WeatherSettings s) {
        return new SpaceWeather(s.enabled(), false, s.enclosure(), s.showRain(), s.showTemperature(), s.showWind(),
                s.temperatureUnit(), s.windUnit(), null, List.of(), null, null, null);
    }
}
