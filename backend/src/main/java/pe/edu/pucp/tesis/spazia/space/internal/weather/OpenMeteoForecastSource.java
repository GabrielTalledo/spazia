package pe.edu.pucp.tesis.spazia.space.internal.weather;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pronóstico de Open-Meteo (CC BY 4.0, sin clave, uso no comercial; CAMBIO-019) con códigos de tiempo de la OMM. Las coordenadas
 * viajan con dos decimales (cerca de 1 km) y no se envía ningún dato personal. Plazo corto para toda la respuesta.
 */
@Component
class OpenMeteoForecastSource implements ForecastSource {

    private final String url;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient http;

    OpenMeteoForecastSource(@Value("${spazia.weather.url:https://api.open-meteo.com/v1/forecast}") String url,
                            @Value("${spazia.weather.timeout:PT4S}") Duration timeout, JsonMapper json) {
        this.url = url;
        this.timeout = timeout;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public List<Point> hourly(double latitude, double longitude, String temperatureUnit, String windUnit) throws IOException {
        String query = String.format(Locale.ROOT, "?latitude=%.2f&longitude=%.2f"
                + "&hourly=temperature_2m,precipitation_probability,wind_speed_10m,weather_code,uv_index"
                + "&temperature_unit=%s&wind_speed_unit=%s&timezone=GMT&forecast_hours=24",
                latitude, longitude, temperatureUnit, windUnit);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + query)).timeout(timeout).GET().build();
            HttpResponse<String> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                throw new IOException("estado " + response.statusCode());
            }
            return parse(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrumpido", e);
        } catch (ExecutionException | TimeoutException | IllegalArgumentException e) {
            throw new IOException("sin respuesta", e);
        }
    }

    List<Point> parse(String body) throws IOException {
        try {
            JsonNode hourly = json.readTree(body).path("hourly");
            JsonNode times = hourly.path("time");
            List<Point> out = new ArrayList<>();
            for (int i = 0; i < times.size(); i++) {
                Double rain = number(hourly, "precipitation_probability", i);
                Double code = number(hourly, "weather_code", i);
                out.add(new Point(LocalDateTime.parse(times.get(i).asString()).toInstant(ZoneOffset.UTC),
                        number(hourly, "temperature_2m", i),
                        rain == null ? null : (int) Math.max(0, Math.min(100, Math.round(rain))),
                        number(hourly, "wind_speed_10m", i), code == null ? null : code.intValue(), number(hourly, "uv_index", i)));
            }
            if (out.isEmpty()) {
                throw new IOException("sin horas");
            }
            return out;
        } catch (JacksonException | DateTimeParseException e) {
            throw new IOException("respuesta inválida", e);
        }
    }

    private static Double number(JsonNode hourly, String field, int i) {
        JsonNode v = hourly.path(field).path(i);
        return v.isNumber() ? v.asDouble() : null;
    }
}
