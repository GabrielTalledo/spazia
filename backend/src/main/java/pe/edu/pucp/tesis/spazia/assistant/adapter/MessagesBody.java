package pe.edu.pucp.tesis.spazia.assistant.adapter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;

/**
 * Cuerpo de la API Messages (SPEC-019 R12, CAMBIO-008). Caché del prompt con hasta 3 de los 4 puntos admitidos: el prefijo estable
 * (herramientas y sistema, que el proveedor ordena en ese orden), el final del historial previo (lo aprovechan los turnos de
 * seguimiento) y el último mensaje (lo aprovechan los pasos de herramientas del mismo turno). El mínimo cacheable de
 * claude-haiku-5-5 es de 512 tokens; el prefijo de herramientas y sistema del asistente ronda los 3 000 (ESTIMADO).
 */
final class MessagesBody {

    private static final Map<String, Object> EPHEMERAL = Map.of("type", "ephemeral");

    /** Cuerpo listo y parámetros efectivos para {@code ai_call} (sin texto). */
    record Built(Map<String, Object> body, Map<String, Object> effective) {
    }

    private final HttpModelAdapter.Settings settings;

    MessagesBody(HttpModelAdapter.Settings settings) {
        this.settings = settings;
    }

    /** {@code forMessages} falso arma el cuerpo de {@code count_tokens}, que no admite {@code max_tokens} ni {@code metadata}. */
    Built build(ModelPort.ModelRequest request, boolean forMessages) {
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> effective = new LinkedHashMap<>();
        int breakpoints = 0;
        body.put("model", settings.model());
        if (forMessages) {
            body.put("max_tokens", request.maxOutputTokens());
        }
        Map<String, Object> system = new LinkedHashMap<>(Map.of("type", "text", "text", request.systemPrompt()));
        if (request.cachePrefix()) {
            system.put("cache_control", EPHEMERAL);
            breakpoints++;
        }
        body.put("system", List.of(system));
        List<Map<String, Object>> tools = new ArrayList<>();
        request.tools().forEach(t -> tools.add(new LinkedHashMap<>(
                Map.of("name", t.name(), "description", t.description(), "input_schema", t.inputSchema()))));
        if (!tools.isEmpty()) {
            body.put("tools", tools);
        }
        List<ModelPort.ModelMessage> messages = request.messages();
        List<Map<String, Object>> rendered = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            boolean mark = request.cachePrefix() && (i == messages.size() - 1 || i == request.historyMessages() - 1);
            breakpoints += mark ? 1 : 0;
            rendered.add(message(messages.get(i), mark));
        }
        body.put("messages", rendered);
        // Razonamiento explícito: el clasificador nunca razona; el chat según configuración (desactivado por omisión).
        String thinking = request.purpose() == ModelPort.Purpose.INTENT ? "disabled" : settings.thinking();
        if (thinking != null && !thinking.isBlank()) {
            body.put("thinking", Map.of("type", thinking));
        }
        if (settings.effort() != null && !settings.effort().isBlank()) {
            body.put("output_config", Map.of("effort", settings.effort()));
        }
        if (forMessages && request.userKey() != null) {
            body.put("metadata", Map.of("user_id", request.userKey()));
        }
        effective.put("purpose", request.purpose().name().toLowerCase(java.util.Locale.ROOT));
        effective.put("max_tokens", request.maxOutputTokens());
        effective.put("thinking", thinking);
        effective.put("effort", settings.effort());
        effective.put("cache_breakpoints", breakpoints);
        effective.put("tools", tools.size());
        return new Built(body, effective);
    }

    private static Map<String, Object> message(ModelPort.ModelMessage message, boolean cacheBreakpoint) {
        List<Map<String, Object>> content = new ArrayList<>();
        for (ModelPort.ContentBlock block : message.content()) {
            content.add(new LinkedHashMap<>(block(block)));
        }
        if (cacheBreakpoint && !content.isEmpty()) {
            Map<String, Object> last = content.getLast();
            // Los bloques de razonamiento no admiten cache_control: se marca el último que sí lo admite.
            for (int i = content.size() - 1; i >= 0; i--) {
                Object type = content.get(i).get("type");
                if (!"thinking".equals(type) && !"redacted_thinking".equals(type)) {
                    last = content.get(i);
                    break;
                }
            }
            last.put("cache_control", EPHEMERAL);
        }
        return Map.of("role", message.role() == ModelPort.ModelMessage.Role.USER ? "user" : "assistant", "content", content);
    }

    private static Map<String, Object> block(ModelPort.ContentBlock block) {
        return switch (block) {
            case ModelPort.Text t -> Map.of("type", "text", "text", t.text());
            case ModelPort.ToolUse u -> Map.of("type", "tool_use", "id", u.callId(), "name", u.name(), "input", u.input());
            case ModelPort.ToolOutput o -> Map.of("type", "tool_result", "tool_use_id", o.callId(), "content", o.json(),
                    "is_error", o.error());
            case ModelPort.Reasoning r -> r.raw();
        };
    }
}
