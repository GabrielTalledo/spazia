package pe.edu.pucp.tesis.spazia.notification.internal;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adaptador de correo del proveedor de partida (D-17, ADR-0016) con el cliente HTTP del JDK, sin SDK. La clave se obtiene del almacén
 * de parámetros por su nombre al primer envío y se conserva en memoria; nunca se registra. Un código distinto de 2xx o un corte de red
 * es {@link DeliveryFailed}: el despachador reintenta. Envío real [NO VERIFICADO] hasta AA-06.
 */
class ResendEmailChannel implements NotificationChannel {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient http;
    private final URI endpoint;
    private final String from;
    private final Supplier<String> apiKeySource;
    private final JsonMapper json;
    private volatile String apiKey;

    ResendEmailChannel(HttpClient http, URI endpoint, String from, Supplier<String> apiKeySource, JsonMapper json) {
        this.http = http;
        this.endpoint = endpoint;
        this.from = from;
        this.apiKeySource = apiKeySource;
        this.json = json;
    }

    @Override
    public String channel() {
        return "email";
    }

    @Override
    public void send(Message message) {
        send(new Envelope(message.to(), message.subject(), message.text(), message.html(), Map.of(), null));
    }

    /** Envía con cabeceras e {@code Idempotency-Key}; ante 401 o 403 vuelve a leer la clave una sola vez (R18). */
    @Override
    public SendResult send(Envelope envelope) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", List.of(envelope.to()));
        body.put("subject", envelope.subject());
        body.put("text", envelope.text());
        if (envelope.html() != null) {
            body.put("html", envelope.html());
        }
        if (envelope.headers() != null && !envelope.headers().isEmpty()) {
            body.put("headers", envelope.headers());
        }
        String payload = json.writeValueAsString(body);
        HttpResponse<String> response = authorized(() -> {
            HttpRequest.Builder request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload));
            if (envelope.idempotencyKey() != null) {
                request.header("Idempotency-Key", envelope.idempotencyKey());
            }
            return request;
        });
        if (response.statusCode() / 100 != 2) {
            throw new DeliveryFailed("El proveedor de correo respondió " + response.statusCode());
        }
        return new SendResult(field(response.body(), "id"));
    }

    /** Estado de entrega según {@code last_event} del proveedor; vacío si no responde o la clave no permite leer. */
    @Override
    public Optional<DeliveryStatus> deliveryStatus(String providerMessageId) {
        if (providerMessageId == null || !providerMessageId.matches("[A-Za-z0-9-]{1,100}")) {
            return Optional.empty();
        }
        try {
            URI uri = URI.create(endpoint.toString() + "/" + providerMessageId);
            HttpResponse<String> response = authorized(() -> HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET());
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            String event = field(response.body(), "last_event");
            return Optional.of(switch (event == null ? "" : event) {
                case "delivered", "opened", "clicked" -> DeliveryStatus.DELIVERED;
                case "bounced" -> DeliveryStatus.BOUNCED;
                case "complained" -> DeliveryStatus.COMPLAINED;
                case "sent", "delivery_delayed", "queued", "scheduled" -> DeliveryStatus.PENDING;
                default -> DeliveryStatus.UNKNOWN;
            });
        } catch (DeliveryFailed e) {
            return Optional.empty();
        }
    }

    private HttpResponse<String> authorized(Supplier<HttpRequest.Builder> request) {
        HttpResponse<String> response = exchange(request.get());
        if (response.statusCode() == 401 || response.statusCode() == 403) {
            apiKey = null;
            response = exchange(request.get());
        }
        return response;
    }

    private HttpResponse<String> exchange(HttpRequest.Builder request) {
        try {
            return http.send(request.header("Authorization", "Bearer " + key()).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new DeliveryFailed("Sin respuesta del proveedor de correo", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeliveryFailed("Envío interrumpido", e);
        }
    }

    private String field(String body, String name) {
        try {
            String value = json.readTree(body).path(name).asString("");
            return value.isBlank() ? null : value;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String key() {
        String k = apiKey;
        if (k == null) {
            try {
                k = apiKeySource.get();
            } catch (RuntimeException e) {
                throw new DeliveryFailed("No se pudo leer la clave del proveedor de correo", e);
            }
            apiKey = k;
        }
        return k;
    }
}
