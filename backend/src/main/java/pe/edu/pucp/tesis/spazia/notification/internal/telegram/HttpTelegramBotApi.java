package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cliente HTTP de la API de bots (FE-37, D-17). El token se obtiene al primer uso, queda solo en memoria y se valida antes de
 * componer la dirección; los errores nombran el método y el tipo de falla, nunca la dirección ni la respuesta (SPEC-026 R17).
 */
class HttpTelegramBotApi implements TelegramBotApi {

    private static final Pattern TOKEN = Pattern.compile("[0-9]{6,12}:[A-Za-z0-9_-]{30,64}");
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_]{5,32}");

    private final HttpClient http;
    private final String base;
    private final Supplier<String> tokenSource;
    private final boolean configured;
    private final JsonMapper json;
    private volatile String token;
    private volatile String username;

    HttpTelegramBotApi(HttpClient http, String base, Supplier<String> tokenSource, boolean configured, JsonMapper json) {
        this.http = http;
        this.base = base;
        this.tokenSource = tokenSource;
        this.configured = configured;
        this.json = json;
    }

    @Override
    public boolean configured() {
        return configured;
    }

    @Override
    public Optional<String> username() {
        if (username == null && configured) {
            try {
                String name = call("getMe", Map.of()).path("username").asString("");
                username = USERNAME.matcher(name).matches() ? name : null;
            } catch (Failure e) {
                return Optional.empty();
            }
        }
        return Optional.ofNullable(username);
    }

    @Override
    public List<Update> updates(long offset) {
        JsonNode result = call("getUpdates",
                Map.of("offset", offset, "limit", 100, "timeout", 0, "allowed_updates", List.of("message")));
        List<Update> out = new ArrayList<>();
        for (JsonNode update : result) {
            JsonNode message = update.path("message");
            boolean direct = "private".equals(message.path("chat").path("type").asString(""));
            out.add(new Update(update.path("update_id").asLong(), direct ? message.path("chat").path("id").asLong() : null,
                    message.path("text").asString("")));
        }
        return out;
    }

    @Override
    public boolean send(long chatId, String text) {
        try {
            call("sendMessage", Map.of("chat_id", chatId, "text", text, "link_preview_options", Map.of("is_disabled", true)));
            return true;
        } catch (Failure e) {
            return false;
        }
    }

    private JsonNode call(String method, Map<String, Object> body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/bot" + token() + "/" + method))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode node = json.readTree(response.body());
            if (response.statusCode() != 200 || !node.path("ok").asBoolean(false)) {
                throw new Failure("Telegram " + method + " respondió " + response.statusCode());
            }
            return node.path("result");
        } catch (IOException e) {
            throw new Failure("Telegram " + method + " no respondió: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("Telegram " + method + " se interrumpió");
        } catch (Failure e) {
            throw e;
        } catch (RuntimeException e) {
            throw new Failure("Telegram " + method + " devolvió una respuesta ilegible");
        }
    }

    private String token() {
        if (token == null) {
            String read;
            try {
                read = tokenSource.get();
            } catch (RuntimeException e) {
                throw new Failure("No se pudo leer el token del bot: " + e.getClass().getSimpleName());
            }
            if (read == null || !TOKEN.matcher(read.strip()).matches()) {
                throw new Failure("El token del bot no tiene el formato esperado");
            }
            token = read.strip();
        }
        return token;
    }
}
