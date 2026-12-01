package pe.edu.pucp.tesis.spazia.space.internal.weather;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import pe.edu.pucp.tesis.spazia.space.SpaceWeather;
import tools.jackson.databind.JsonNode;

/** Configuración y lectura del pronóstico del espacio (getWeatherSettings, putWeatherSettings, getSpaceWeather; CAMBIO-019). */
@RestController
class WeatherController {

    private static final Set<String> ALL = Set.of("user", "operator", "admin");
    private static final Set<String> STAFF = Set.of("operator", "admin");
    private static final Set<String> ADMIN = Set.of("admin");

    private final WeatherService service;
    private final WeatherSettingsStore store;
    private final PublicSpaceQuery spaces;
    private final SpaceAccessPolicy access;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;

    WeatherController(WeatherService service, WeatherSettingsStore store, PublicSpaceQuery spaces, SpaceAccessPolicy access,
                      ProblemFactory problems, ApplicationEventPublisher events) {
        this.service = service;
        this.store = store;
        this.spaces = spaces;
        this.access = access;
        this.problems = problems;
        this.events = events;
    }

    @GetMapping("/api/v1/spaces/{space_id}/weather-settings")
    ResponseEntity<?> settings(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        ResponseEntity<?> no = denied(spaceId, STAFF, request);
        return no != null ? no : ResponseEntity.ok(view(spaceId, store.find(spaceId).orElse(WeatherSettings.NONE)));
    }

    @PutMapping("/api/v1/spaces/{space_id}/weather-settings")
    @Transactional
    ResponseEntity<?> save(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, Authentication auth,
                           HttpServletRequest request) {
        ResponseEntity<?> no = denied(spaceId, ADMIN, request);
        if (no != null) {
            return no;
        }
        List<FieldIssue> issues = new ArrayList<>();
        WeatherSettings s = read(body, issues);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID userId = ((Actor) auth.getPrincipal()).userId();
        store.save(spaceId, s, userId);
        events.publishEvent(new AuditRequested("space.weather_settings", "space", spaceId, spaceId, userId,
                Map.of("enabled", s.enabled())));
        return ResponseEntity.ok(view(spaceId, s));
    }

    @GetMapping("/api/v1/spaces/{space_id}/weather")
    ResponseEntity<?> weather(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        ResponseEntity<?> no = denied(spaceId, ALL, request);
        return no != null ? no : ResponseEntity.ok(view(service.weather(spaceId)));
    }

    private ResponseEntity<?> denied(UUID spaceId, Set<String> roles, HttpServletRequest request) {
        return switch (access.check(spaceId, roles)) {
            case ALLOWED -> spaces.card(spaceId).isPresent() ? null : problems.response(request, 404, null);
            case NOT_VISIBLE -> problems.response(request, 404, null);
            case FORBIDDEN -> problems.response(request, 403, null);
        };
    }

    /** Lee el cuerpo con sus valores por omisión; sin {@code enabled} decide el cerramiento. */
    static WeatherSettings read(JsonNode body, List<FieldIssue> issues) {
        WeatherSettings d = WeatherSettings.NONE;
        String enclosure = body.path("enclosure").isString() ? body.path("enclosure").asString() : null;
        if (!body.path("enclosure").isMissingNode() && !body.path("enclosure").isNull()
                && (enclosure == null || !Set.of("open", "semi_open", "closed").contains(enclosure))) {
            issues.add(new FieldIssue("enclosure", "Elige abierto, techado o semicerrado, o cerrado."));
        }
        int threshold = body.path("rain_threshold_percent").asInt(d.rainThresholdPercent());
        if (threshold < 10 || threshold > 100) {
            issues.add(new FieldIssue("rain_threshold_percent", "El umbral de lluvia va de 10 a 100."));
        }
        String temperature = body.path("temperature_unit").asString(d.temperatureUnit());
        if (!Set.of("celsius", "fahrenheit").contains(temperature)) {
            issues.add(new FieldIssue("temperature_unit", "Elige grados Celsius o Fahrenheit."));
        }
        String wind = body.path("wind_unit").asString(d.windUnit());
        if (!Set.of("kmh", "ms").contains(wind)) {
            issues.add(new FieldIssue("wind_unit", "Elige kilómetros por hora o metros por segundo."));
        }
        Double lat = coordinate(body, "latitude", 90, issues);
        Double lon = coordinate(body, "longitude", 180, issues);
        if ((lat == null) != (lon == null)) {
            issues.add(new FieldIssue(lat == null ? "latitude" : "longitude", "Escribe la latitud y la longitud, o ninguna."));
        }
        boolean enabled = body.path("enabled").isBoolean() ? body.path("enabled").asBoolean()
                : WeatherSettings.enabledByDefault(enclosure);
        return new WeatherSettings(enclosure, enabled, body.path("show_rain").asBoolean(d.showRain()),
                body.path("show_temperature").asBoolean(d.showTemperature()), body.path("show_wind").asBoolean(d.showWind()),
                threshold, temperature, wind, lat, lon);
    }

    private static Double coordinate(JsonNode body, String field, int limit, List<FieldIssue> issues) {
        JsonNode v = body.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return null;
        }
        if (!v.isNumber() || Math.abs(v.asDouble()) > limit) {
            issues.add(new FieldIssue(field, "La coordenada está fuera de rango."));
            return null;
        }
        return v.asDouble();
    }

    private Map<String, Object> view(UUID spaceId, WeatherSettings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enclosure", s.enclosure());
        m.put("enabled", s.enabled());
        m.put("show_rain", s.showRain());
        m.put("show_temperature", s.showTemperature());
        m.put("show_wind", s.showWind());
        m.put("rain_threshold_percent", s.rainThresholdPercent());
        m.put("temperature_unit", s.temperatureUnit());
        m.put("wind_unit", s.windUnit());
        m.put("latitude", s.latitude());
        m.put("longitude", s.longitude());
        m.put("has_location", s.latitude() != null || spaces.card(spaceId).map(c -> c.latitude() != null).orElse(false));
        return m;
    }

    private static Map<String, Object> view(SpaceWeather w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", w.enabled());
        m.put("available", w.available());
        m.put("show_rain", w.showRain());
        m.put("show_temperature", w.showTemperature());
        m.put("show_wind", w.showWind());
        m.put("temperature_unit", w.temperatureUnit());
        m.put("wind_unit", w.windUnit());
        Map<String, Object> alert = null;
        if (w.rainAlert() != null) {
            alert = new LinkedHashMap<>();
            alert.put("at", w.rainAlert().at().toString());
            alert.put("probability_percent", w.rainAlert().probabilityPercent());
        }
        m.put("rain_alert", alert);
        m.put("hours", w.hours().stream().map(h -> {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("at", h.at().toString());
            x.put("temperature", h.temperature());
            x.put("rain_probability_percent", h.rainProbabilityPercent());
            x.put("wind_speed", h.windSpeed());
            x.put("weather_code", h.weatherCode());
            return x;
        }).toList());
        m.put("uv_index", w.uvIndex());
        m.put("fetched_at", w.fetchedAt() == null ? null : w.fetchedAt().toString());
        m.put("attribution", w.attribution());
        return m;
    }
}
