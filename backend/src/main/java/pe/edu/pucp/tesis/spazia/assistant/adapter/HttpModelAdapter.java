package pe.edu.pucp.tesis.spazia.assistant.adapter;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adaptador de la API Messages del proveedor con el cliente HTTP del JDK (SD-08, ADR del asistente): URL, modelo, versión y clave
 * llegan del almacén de parámetros. Clasifica los errores para la resiliencia, fija el razonamiento y el esfuerzo de forma explícita,
 * marca la caché del prompt y envía la huella de la persona. No registra peticiones, respuestas ni la clave (SPEC-019 R13).
 */
public class HttpModelAdapter implements ModelPort {

    private static final Logger LOG = LoggerFactory.getLogger(HttpModelAdapter.class);

    /**
     * Valores de configuración; la clave nunca se imprime. {@code thinking} es {@code disabled} o {@code adaptive}; {@code effort}
     * vacío no envía {@code output_config} (claude-haiku-5-5 admite {@code disabled} con esfuerzo {@code high} o menor).
     */
    public record Settings(String baseUrl, String model, String apiVersion, String apiKey, Duration timeout, String thinking,
                           String effort) {

        public Settings(String baseUrl, String model, String apiVersion, String apiKey, Duration timeout) {
            this(baseUrl, model, apiVersion, apiKey, timeout, "disabled", null);
        }

        @Override
        public String toString() {
            return "Settings[model=" + model + ", thinking=" + thinking + ", effort=" + effort + "]";
        }
    }

    private final Settings settings;
    private final JsonMapper mapper;
    private final HttpClient client;
    private final MessagesBody bodies;

    public HttpModelAdapter(Settings settings, JsonMapper mapper) {
        this.settings = settings;
        this.mapper = mapper;
        this.client = HttpClient.newBuilder().connectTimeout(settings.timeout()).build();
        this.bodies = new MessagesBody(settings);
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        MessagesBody.Built built = bodies.build(request, true);
        HttpResponse<String> response = send("/v1/messages", built.body());
        String requestId = response.headers().firstValue("request-id").orElse(null);
        if (response.statusCode() != 200) {
            throw failure(response, requestId);
        }
        try {
            return parse(mapper.readTree(response.body()), requestId, built.effective());
        } catch (tools.jackson.core.JacksonException e) {
            throw new ModelUnavailable("bad_response", e, 0, null, requestId);
        }
    }

    /** Conteo exacto con {@code count_tokens}; ante cualquier fallo, vacío (rige la estimación). */
    @Override
    public OptionalInt countTokens(ModelRequest request) {
        try {
            HttpResponse<String> response = send("/v1/messages/count_tokens", bodies.build(request, false).body());
            if (response.statusCode() != 200) {
                return OptionalInt.empty();
            }
            JsonNode tokens = mapper.readTree(response.body()).path("input_tokens");
            return tokens.isInt() ? OptionalInt.of(tokens.asInt()) : OptionalInt.empty();
        } catch (ModelUnavailable | tools.jackson.core.JacksonException e) {
            return OptionalInt.empty();
        }
    }

    private HttpResponse<String> send(String path, Map<String, Object> body) {
        HttpRequest http = HttpRequest.newBuilder(URI.create(settings.baseUrl() + path))
                .timeout(settings.timeout())
                .header("content-type", "application/json")
                .header("x-api-key", settings.apiKey())
                .header("anthropic-version", settings.apiVersion())
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        try {
            return client.send(http, HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            LOG.warn("El proveedor del asistente no respondió a tiempo ({} s, {})", settings.timeout().toSeconds(), path);
            throw new ModelUnavailable("timeout", e, 0, null, null);
        } catch (IOException e) {
            LOG.warn("Error de E/S con el proveedor del asistente ({}, {})", e.getClass().getSimpleName(), path);
            throw new ModelUnavailable("io", e, 0, null, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUnavailable("interrupted", e, 0, null, null);
        }
    }

    /** Un 4xx de cliente es error de configuración: se registra con su causa probable, el tipo y el id, nunca la clave. */
    private ModelUnavailable failure(HttpResponse<String> response, String requestId) {
        int status = response.statusCode();
        ModelUnavailable error = new ModelUnavailable("http_" + status, null, status,
                retryAfter(response.headers().firstValue("retry-after").orElse(null)), requestId);
        String type = errorType(response.body());
        if (status == 401 || status == 403) {
            LOG.error("Credencial del proveedor del asistente rechazada (HTTP {}, {}: {}; petición {})", status, type,
                    configHint(status), requestId);
        } else if (error.clientError()) {
            LOG.warn("Configuración del proveedor del asistente rechazada (HTTP {}, {}: {}; petición {})", status, type,
                    configHint(status), requestId);
        } else {
            LOG.warn("El proveedor del asistente respondió HTTP {} ({}; petición {})", status, type, requestId);
        }
        return error;
    }

    static String configHint(int status) {
        return switch (status) {
            case 401 -> "clave del proveedor inválida o revocada";
            case 403 -> "la clave no tiene permiso para este modelo";
            case 404 -> "modelo o ruta inexistente";
            case 400 -> "parámetro no admitido por el modelo";
            case 413 -> "petición demasiado grande";
            default -> "petición rechazada";
        };
    }

    private String errorType(String body) {
        try {
            return mapper.readTree(body).path("error").path("type").asString("desconocido");
        } catch (RuntimeException e) {
            return "desconocido";
        }
    }

    /** {@code retry-after} en segundos o como fecha HTTP. */
    static Duration retryAfter(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return Duration.ofMillis((long) (Double.parseDouble(header.strip()) * 1000));
        } catch (NumberFormatException e) {
            try {
                Duration d = Duration.between(Instant.now(),
                        ZonedDateTime.parse(header.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                return d.isNegative() ? Duration.ZERO : d;
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private ModelResponse parse(JsonNode root, String requestId, Map<String, Object> effective) {
        List<ContentBlock> content = new ArrayList<>();
        for (JsonNode node : root.path("content")) {
            switch (node.path("type").asString("")) {
                case "text" -> content.add(new Text(node.path("text").asString("")));
                case "tool_use" -> content.add(new ToolUse(node.path("id").asString(""), node.path("name").asString(""),
                        mapper.convertValue(node.path("input"), Map.class)));
                case "thinking", "redacted_thinking" -> content.add(new Reasoning(mapper.convertValue(node, Map.class)));
                default -> {
                    // Otros bloques del proveedor no llegan a la persona.
                }
            }
        }
        StopReason stop = switch (root.path("stop_reason").asString("")) {
            case "tool_use" -> StopReason.TOOL_USE;
            case "max_tokens" -> StopReason.MAX_TOKENS;
            case "refusal" -> StopReason.REFUSAL;
            default -> StopReason.END_TURN;
        };
        Map<String, Object> eff = new LinkedHashMap<>(effective);
        eff.put("stop_reason", root.path("stop_reason").asString(""));
        String id = requestId != null ? requestId : root.path("id").asString(null);
        return new ModelResponse(content, stop, usage(root.path("usage")), root.path("model").asString(settings.model()), id, eff);
    }

    /** Lee también el desglose de caché por duración y los tokens de razonamiento de la salida. */
    static Usage usage(JsonNode usage) {
        JsonNode breakdown = usage.path("cache_creation");
        int write5m = breakdown.path("ephemeral_5m_input_tokens").asInt(0);
        int write1h = breakdown.path("ephemeral_1h_input_tokens").asInt(0);
        int writeTotal = usage.path("cache_creation_input_tokens").asInt(write5m + write1h);
        return new Usage(usage.path("input_tokens").asInt(0), usage.path("output_tokens").asInt(0),
                usage.path("cache_read_input_tokens").asInt(0), Math.max(writeTotal, write5m + write1h), write1h,
                usage.path("output_tokens_details").path("thinking_tokens").asInt(0));
    }
}
