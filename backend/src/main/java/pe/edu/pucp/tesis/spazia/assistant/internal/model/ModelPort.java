package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/** Puerto hacia el proveedor del modelo (SPEC-019 §2.2, SD-08): el adaptador HTTP y el doble de pruebas lo implementan. */
public interface ModelPort {

    /** Lanza {@link ModelUnavailable} si no hay respuesta, el proveedor responde con error o se excede el tiempo. */
    ModelResponse complete(ModelRequest request);

    /** Tokens de entrada exactos de la petición; vacío si el proveedor no lo ofrece o falla (rige la estimación). */
    default OptionalInt countTokens(ModelRequest request) {
        return OptionalInt.empty();
    }

    /** Uso de la llamada: chat del asistente, clasificador de intención o narración (fija razonamiento y esfuerzo). */
    enum Purpose { CHAT, INTENT, NARRATION }

    /**
     * Petición al proveedor. {@code historyMessages} cuenta los mensajes de turnos previos (el segundo punto de caché va al final
     * de ellos); {@code userKey} es la huella no reversible de la persona para {@code metadata.user_id}.
     */
    record ModelRequest(String systemPrompt, List<ToolDefinition> tools, List<ModelMessage> messages, int maxOutputTokens,
                        boolean cachePrefix, Purpose purpose, String userKey, int historyMessages) {

        public ModelRequest(String systemPrompt, List<ToolDefinition> tools, List<ModelMessage> messages, int maxOutputTokens,
                boolean cachePrefix) {
            this(systemPrompt, tools, messages, maxOutputTokens, cachePrefix, Purpose.CHAT, null, 0);
        }

        public ModelRequest withMaxOutputTokens(int tokens) {
            return new ModelRequest(systemPrompt, tools, messages, tokens, cachePrefix, purpose, userKey, historyMessages);
        }
    }

    record ToolDefinition(String name, String description, Map<String, Object> inputSchema) {
    }

    record ModelMessage(Role role, List<ContentBlock> content) {

        public enum Role { USER, ASSISTANT }
    }

    sealed interface ContentBlock permits Text, ToolUse, ToolOutput, Reasoning {
    }

    record Text(String text) implements ContentBlock {
    }

    record ToolUse(String callId, String name, Map<String, Object> input) implements ContentBlock {
    }

    record ToolOutput(String callId, String json, boolean error) implements ContentBlock {
    }

    /** Bloque de razonamiento del proveedor: vuelve intacto en el paso siguiente y nunca se muestra. */
    record Reasoning(Map<String, Object> raw) implements ContentBlock {
    }

    /** Respuesta con el identificador de la petición del proveedor y los parámetros efectivos (observabilidad, sin texto). */
    record ModelResponse(List<ContentBlock> content, StopReason stopReason, Usage usage, String model, String requestId,
                         Map<String, Object> effective) {

        public ModelResponse(List<ContentBlock> content, StopReason stopReason, Usage usage, String model) {
            this(content, stopReason, usage, model, null, Map.of());
        }

        public boolean hasOutput() {
            return content.stream().anyMatch(b -> b instanceof ToolUse || b instanceof Text t && !t.text().isBlank());
        }
    }

    enum StopReason { END_TURN, TOOL_USE, MAX_TOKENS, REFUSAL }

    /**
     * Uso informado por el proveedor. {@code cacheWriteTokens} es el total escrito en caché; {@code cacheWrite1hTokens}, la parte
     * con duración de 1 h (tarifa mayor); {@code thinkingTokens}, la parte de la salida que fue razonamiento.
     */
    record Usage(int inputTokens, int outputTokens, int cacheReadTokens, int cacheWriteTokens, int cacheWrite1hTokens,
                 int thinkingTokens) {

        public Usage(int inputTokens, int outputTokens, int cacheReadTokens, int cacheWriteTokens) {
            this(inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens, 0, 0);
        }

        public Usage plus(Usage other) {
            return new Usage(inputTokens + other.inputTokens, outputTokens + other.outputTokens,
                    cacheReadTokens + other.cacheReadTokens, cacheWriteTokens + other.cacheWriteTokens,
                    cacheWrite1hTokens + other.cacheWrite1hTokens, thinkingTokens + other.thinkingTokens);
        }
    }

    /**
     * Fallo del proveedor. Con {@code status} se separa lo transitorio (408, 429, 529, 5xx, E/S: se reintenta y cuenta para el
     * circuito) de lo permanente del cliente (400, 401, 403, 404: configuración; ni se reintenta ni abre el circuito).
     */
    final class ModelUnavailable extends RuntimeException {

        private final int status;
        private final transient Duration retryAfter;
        private final String requestId;

        public ModelUnavailable(String reason, Throwable cause) {
            this(reason, cause, statusOf(reason), null, null);
        }

        public ModelUnavailable(String reason, Throwable cause, int status, Duration retryAfter, String requestId) {
            super(reason, cause);
            this.status = status;
            this.retryAfter = retryAfter;
            this.requestId = requestId;
        }

        private static int statusOf(String reason) {
            try {
                return reason != null && reason.startsWith("http_") ? Integer.parseInt(reason.substring(5)) : 0;
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        public int status() {
            return status;
        }

        public Duration retryAfter() {
            return retryAfter;
        }

        public String requestId() {
            return requestId;
        }

        public boolean clientError() {
            return status >= 400 && status < 500 && status != 408 && status != 429;
        }

        public boolean retryable() {
            String reason = getMessage();
            return status == 408 || status == 429 || status >= 500 || "io".equals(reason) || "timeout".equals(reason);
        }

        /** Cuenta para el circuito todo lo que no sea error del cliente, interrupción o el propio circuito abierto. */
        public boolean countsForCircuit() {
            String reason = getMessage();
            return !clientError() && !"interrupted".equals(reason) && !"circuit_open".equals(reason);
        }
    }
}
