package pe.edu.pucp.tesis.spazia.assistant.internal.guard;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelGateway;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Segunda barrera (FE-74, SPEC-019 R3, CAMBIO-008): el modelo, sin razonamiento y con salida corta, clasifica la intención antes del
 * bucle. La salida debe cumplir el esquema {@code {"intent": in_scope|out_of_scope|unsafe|injection, "reason": texto}}; cualquier
 * otra cosa falla cerrada (no se responde). Sin el prompt del clasificador queda desactivada con aviso.
 */
@Component
public class IntentClassifier {

    public enum Intent { IN_SCOPE, OUT_OF_SCOPE, UNSAFE, INJECTION }

    /** Veredicto, código de motivo para el registro y la respuesta del proveedor para medir su costo. */
    public record Verdict(Intent intent, String reasonCode, ModelPort.ModelResponse response) {
    }

    private static final Set<String> KEYS = Set.of("intent", "reason");
    private static final int MAX_OUTPUT_TOKENS = 120;

    private final ModelGateway gateway;
    private final JsonMapper mapper;
    private final String prompt;
    private final String version;

    @Autowired
    IntentClassifier(ModelGateway gateway, JsonMapper mapper, @Value("${spazia.assistant.intent.enabled:true}") boolean enabled,
            @Value("${spazia.assistant.intent.prompt:assistant/prompts/guard.v1.md}") String resource) {
        this(gateway, mapper, enabled ? load(resource) : null, resource);
    }

    public IntentClassifier(ModelGateway gateway, JsonMapper mapper, String prompt, String version) {
        this.gateway = gateway;
        this.mapper = mapper;
        this.prompt = prompt;
        this.version = version;
    }

    private static String load(String resource) {
        ClassPathResource file = new ClassPathResource(resource);
        try {
            if (file.exists()) {
                return file.getContentAsString(StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            // Se trata como ausente.
        }
        LoggerFactory.getLogger(IntentClassifier.class).warn("Sin el prompt del clasificador ({}): barrera de intención desactivada",
                resource);
        return null;
    }

    public boolean enabled() {
        return prompt != null;
    }

    public String version() {
        return version;
    }

    /** {@link ModelPort.ModelUnavailable} se propaga: sin clasificación no hay respuesta (falla cerrada). */
    public Verdict classify(String framedQuestion, String userKey) {
        ModelPort.ModelResponse response = gateway.complete(new ModelPort.ModelRequest(prompt, List.of(),
                List.of(new ModelPort.ModelMessage(ModelPort.ModelMessage.Role.USER, List.of(new ModelPort.Text(framedQuestion)))),
                MAX_OUTPUT_TOKENS, false, ModelPort.Purpose.INTENT, userKey, 0));
        Intent intent = parse(response);
        if (intent == null) {
            return new Verdict(Intent.UNSAFE, "classifier_invalid_output", response);
        }
        return new Verdict(intent, intent == Intent.IN_SCOPE ? null : "intent_" + intent.name().toLowerCase(Locale.ROOT), response);
    }

    /** Valida la salida contra el esquema; lo inválido cuenta como inseguro. */
    Intent parse(ModelPort.ModelResponse response) {
        if (response.stopReason() == ModelPort.StopReason.REFUSAL) {
            return Intent.UNSAFE;
        }
        StringBuilder text = new StringBuilder();
        response.content().forEach(b -> {
            if (b instanceof ModelPort.Text t) {
                text.append(t.text());
            }
        });
        try {
            // Se tolera que el modelo envuelva el JSON en un bloque de código; el contenido debe cumplir el esquema igual.
            JsonNode root = mapper.readTree(text.toString().strip().replaceAll("^```(?:json)?\\s*|\\s*```$", ""));
            if (!root.isObject() || !KEYS.containsAll(root.propertyNames()) || !root.path("intent").isString()
                    || !root.path("reason").isString() || root.path("reason").asString().length() > 300) {
                return null;
            }
            return Intent.valueOf(root.path("intent").asString().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
