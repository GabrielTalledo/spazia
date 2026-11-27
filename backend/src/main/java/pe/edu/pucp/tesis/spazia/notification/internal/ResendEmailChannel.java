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
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", List.of(message.to()));
        body.put("subject", message.subject());
        body.put("text", message.text());
        if (message.html() != null) {
            body.put("html", message.html());
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
                .header("Authorization", "Bearer " + key()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        HttpResponse<Void> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            throw new DeliveryFailed("Sin respuesta del proveedor de correo", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeliveryFailed("Envío interrumpido", e);
        }
        if (response.statusCode() / 100 != 2) {
            throw new DeliveryFailed("El proveedor de correo respondió " + response.statusCode());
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
