package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import java.util.List;
import java.util.Map;

/** Puerto hacia el proveedor del modelo (SPEC-019 §2.2, SD-08): el adaptador HTTP y el doble de pruebas lo implementan. */
public interface ModelPort {

    /** Lanza {@link ModelUnavailable} si no hay respuesta, el proveedor responde 5xx o 429, o se excede el tiempo. */
    ModelResponse complete(ModelRequest request);

    record ModelRequest(String systemPrompt, List<ToolDefinition> tools, List<ModelMessage> messages, int maxOutputTokens,
                        boolean cachePrefix) {
    }

    record ToolDefinition(String name, String description, Map<String, Object> inputSchema) {
    }

    record ModelMessage(Role role, List<ContentBlock> content) {

        public enum Role { USER, ASSISTANT }
    }

    sealed interface ContentBlock permits Text, ToolUse, ToolOutput {
    }

    record Text(String text) implements ContentBlock {
    }

    record ToolUse(String callId, String name, Map<String, Object> input) implements ContentBlock {
    }

    record ToolOutput(String callId, String json, boolean error) implements ContentBlock {
    }

    record ModelResponse(List<ContentBlock> content, StopReason stopReason, Usage usage, String model) {
    }

    enum StopReason { END_TURN, TOOL_USE, MAX_TOKENS, REFUSAL }

    record Usage(int inputTokens, int outputTokens, int cacheReadTokens, int cacheWriteTokens) {
    }

    final class ModelUnavailable extends RuntimeException {

        public ModelUnavailable(String reason, Throwable cause) {
            super(reason, cause);
        }
    }
}
