package pe.edu.pucp.tesis.spazia.assistant.adapter;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adaptador del proveedor del modelo con el cliente HTTP del JDK (SD-08, ADR del asistente): URL, modelo, versión y clave llegan del
 * almacén de parámetros. No registra peticiones ni respuestas (SPEC-019 R13).
 */
public class HttpModelAdapter implements ModelPort {

    /** Valores leídos de la configuración; la clave nunca se imprime. */
    public record Settings(String baseUrl, String model, String apiVersion, String apiKey, Duration timeout) {
        @Override
        public String toString() {
            return "Settings[model=" + model + "]";
        }
    }

    private static final Map<String, Object> EPHEMERAL = Map.of("type", "ephemeral");

    private final Settings settings;
    private final JsonMapper mapper;
    private final HttpClient client;

    public HttpModelAdapter(Settings settings, JsonMapper mapper) {
        this.settings = settings;
        this.mapper = mapper;
        this.client = HttpClient.newBuilder().connectTimeout(settings.timeout()).build();
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        HttpRequest http = HttpRequest.newBuilder(URI.create(settings.baseUrl() + "/v1/messages"))
                .timeout(settings.timeout())
                .header("content-type", "application/json")
                .header("x-api-key", settings.apiKey())
                .header("anthropic-version", settings.apiVersion())
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body(request))))
                .build();
        try {
            HttpResponse<String> response = client.send(http, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new ModelUnavailable("http_" + response.statusCode(), null);
            }
            return parse(mapper.readTree(response.body()));
        } catch (IOException e) {
            throw new ModelUnavailable("io", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelUnavailable("interrupted", e);
        } catch (tools.jackson.core.JacksonException e) {
            throw new ModelUnavailable("bad_response", e);
        }
    }

    private Map<String, Object> body(ModelRequest request) {
        List<Map<String, Object>> tools = new ArrayList<>();
        request.tools().forEach(t -> tools.add(new LinkedHashMap<>(
                Map.of("name", t.name(), "description", t.description(), "input_schema", t.inputSchema()))));
        Map<String, Object> system = new LinkedHashMap<>(Map.of("type", "text", "text", request.systemPrompt()));
        // El prefijo estable (herramientas e instrucciones) se marca para la caché del proveedor (R12).
        if (request.cachePrefix()) {
            system.put("cache_control", EPHEMERAL);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("max_tokens", request.maxOutputTokens());
        body.put("system", List.of(system));
        if (!tools.isEmpty()) {
            body.put("tools", tools);
        }
        body.put("messages", request.messages().stream().map(m -> Map.of(
                "role", m.role() == ModelMessage.Role.USER ? "user" : "assistant",
                "content", m.content().stream().map(HttpModelAdapter::block).toList())).toList());
        return body;
    }

    private static Map<String, Object> block(ContentBlock block) {
        return switch (block) {
            case Text t -> Map.of("type", "text", "text", t.text());
            case ToolUse u -> Map.of("type", "tool_use", "id", u.callId(), "name", u.name(), "input", u.input());
            case ToolOutput o -> Map.of("type", "tool_result", "tool_use_id", o.callId(), "content", o.json(), "is_error", o.error());
        };
    }

    @SuppressWarnings("unchecked")
    private ModelResponse parse(JsonNode root) {
        List<ContentBlock> content = new ArrayList<>();
        for (JsonNode node : root.path("content")) {
            String type = node.path("type").asString("");
            if (type.equals("text")) {
                content.add(new Text(node.path("text").asString("")));
            } else if (type.equals("tool_use")) {
                content.add(new ToolUse(node.path("id").asString(""), node.path("name").asString(""),
                        mapper.convertValue(node.path("input"), Map.class)));
            }
        }
        StopReason stop = switch (root.path("stop_reason").asString("")) {
            case "tool_use" -> StopReason.TOOL_USE;
            case "max_tokens" -> StopReason.MAX_TOKENS;
            case "refusal" -> StopReason.REFUSAL;
            default -> StopReason.END_TURN;
        };
        JsonNode usage = root.path("usage");
        return new ModelResponse(content, stop, new Usage(usage.path("input_tokens").asInt(0), usage.path("output_tokens").asInt(0),
                usage.path("cache_read_input_tokens").asInt(0), usage.path("cache_creation_input_tokens").asInt(0)),
                root.path("model").asString(settings.model()));
    }
}
