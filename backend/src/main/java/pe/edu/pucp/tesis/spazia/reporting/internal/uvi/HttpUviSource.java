package pe.edu.pucp.tesis.spazia.reporting.internal.uvi;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Fuente HTTP de IUV horario con el formato {@code hourly.time[]} y {@code hourly.uv_index[]} (SPEC-028 R6 y R7, DPR-066).
 * {@code senamhi} es la oficial y exige {@code spazia.uvi.url}: hoy no existe un servicio legible por máquina
 * (docs/research/F5-fuentes.md), así que sin dirección no aporta serie. {@code fallback} es el respaldo rotulado de Open-Meteo
 * (CC BY 4.0), que publica cada valor como la media de la hora anterior: se corre una hora para compararlo con el intervalo medido
 * (la hora 23 queda sin dato). Las coordenadas se envían con dos decimales (cerca de 1 km) y no viaja ningún dato personal.
 */
class HttpUviSource implements OfficialUviSource {

    private static final String FALLBACK_URL = "https://api.open-meteo.com/v1/forecast";
    /** Tope del cuerpo: un día de IUV horario ocupa unos 2 KiB; más de 256 KiB no es una respuesta legítima. */
    static final int MAX_BODY_BYTES = 256 * 1024;

    private final String name;
    private final String kind;
    private final String url;
    private final Duration timeout;
    /** Horas entre la marca de la fuente y el inicio del intervalo que describe. */
    private final int precedingHours;
    private final ObjectMapper json;
    private final HttpClient http;

    private HttpUviSource(String name, String kind, String url, Duration timeout, ObjectMapper json) {
        this.name = name;
        this.kind = kind;
        this.url = url;
        this.timeout = timeout;
        this.precedingHours = "fallback".equals(kind) ? 1 : 0;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    /** Vacío con {@code none}, o con {@code senamhi} sin dirección. */
    static Optional<OfficialUviSource> of(String source, String url, Duration timeout, ObjectMapper json) {
        boolean noUrl = url == null || url.isBlank();
        if ("senamhi".equals(source) && !noUrl) {
            return Optional.of(new HttpUviSource("SENAMHI", "official", url, timeout, json));
        }
        if ("fallback".equals(source)) {
            return Optional.of(new HttpUviSource("Open-Meteo (CC BY 4.0)", "fallback", noUrl ? FALLBACK_URL : url, timeout, json));
        }
        return Optional.empty();
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String kind() {
        return kind;
    }

    @Override
    public Map<Integer, Double> hourly(double latitude, double longitude, LocalDate date, ZoneId zone)
            throws IOException, InterruptedException {
        String query = String.format(Locale.ROOT, "?latitude=%.2f&longitude=%.2f&hourly=uv_index&timezone=%s&start_date=%s&end_date=%s",
                latitude, longitude, URLEncoder.encode(zone.getId(), StandardCharsets.UTF_8), date, date);
        HttpResponse<String> response = send(query);
        if (response.statusCode() != 200) {
            throw new IOException("estado " + response.statusCode());
        }
        return parse(response.body(), date);
    }

    /** El plazo cubre la respuesta completa, no solo sus cabeceras (R7); el cuerpo se corta al pasar el tope. */
    private HttpResponse<String> send(String query) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> pending;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + query)).GET().build();
            pending = http.sendAsync(request, info -> new CappedBody(MAX_BODY_BYTES));
        } catch (IllegalArgumentException e) {
            throw new IOException("dirección inválida", e);
        }
        try {
            return pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new HttpTimeoutException("plazo agotado");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io && "respuesta demasiado grande".equals(io.getMessage())) {
                throw io;
            }
            throw new IOException("sin respuesta", e.getCause());
        }
    }

    private Map<Integer, Double> parse(String body, LocalDate date) throws IOException {
        try {
            JsonNode hourly = json.readTree(body).path("hourly");
            JsonNode times = hourly.path("time");
            JsonNode values = hourly.path("uv_index");
            Map<Integer, Double> out = new HashMap<>();
            for (int i = 0; i < times.size() && i < values.size(); i++) {
                LocalDateTime time = LocalDateTime.parse(times.get(i).asString()).minusHours(precedingHours);
                JsonNode value = values.get(i);
                if (!time.toLocalDate().equals(date) || value.isNull()) {
                    continue;
                }
                if (!value.isNumber() || !(value.asDouble() >= 0 && value.asDouble() <= 20)) {
                    throw new IOException("valor fuera de rango");
                }
                out.put(time.getHour(), Math.round(value.asDouble() * 10) / 10.0);
            }
            if (out.isEmpty()) {
                throw new IOException("no cubre la fecha");
            }
            return out;
        } catch (JacksonException | DateTimeParseException e) {
            throw new IOException("respuesta inválida", e);
        }
    }

    /** Acumula el cuerpo y lo rechaza con {@link IOException} en cuanto supera el tope, sin esperar a que termine. */
    private static final class CappedBody implements HttpResponse.BodySubscriber<String> {

        private final int max;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<String> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int max) {
            this.max = max;
        }

        @Override
        public CompletionStage<String> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            if (result.isDone()) {
                return;
            }
            for (ByteBuffer item : items) {
                if (buffer.size() + item.remaining() > max) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("respuesta demasiado grande"));
                    return;
                }
                byte[] chunk = new byte[item.remaining()];
                item.get(chunk);
                buffer.write(chunk, 0, chunk.length);
            }
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            result.complete(buffer.toString(StandardCharsets.UTF_8));
        }
    }
}
