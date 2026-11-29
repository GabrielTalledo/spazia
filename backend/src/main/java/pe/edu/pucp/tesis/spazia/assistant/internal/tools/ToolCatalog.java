package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Catálogo versionado de herramientas (FE-74, SPEC-019 R1). v1 copia los esquemas Tool* del contrato; v2 los proyecta para el
 * modelo con descripciones ricas y el espacio opcional, que sale del contexto del turno (CAMBIO-008).
 */
@Component
public class ToolCatalog {

    /** Definición de una herramienta con los roles que la pueden usar. */
    public record Tool(String id, String name, Set<String> roles, String description, Map<String, Object> inputSchema) {
    }

    private final List<Tool> tools;
    private final String version;

    ToolCatalog(JsonMapper mapper) {
        this(mapper, "v1");
    }

    @Autowired
    ToolCatalog(JsonMapper mapper, @Value("${spazia.assistant.prompt-version:v1}") String promptVersion) {
        this.version = resolve(promptVersion);
        try (InputStream in = new ClassPathResource("assistant/prompts/tools." + version + ".json").getInputStream()) {
            List<Map<String, Object>> raw = mapper.readValue(in, new TypeReference<>() {
            });
            tools = raw.stream().map(ToolCatalog::tool).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Acepta «v2», «2» o «V2»; cualquier otra versión no publicada falla al arrancar. */
    static String resolve(String promptVersion) {
        String v = promptVersion == null || promptVersion.isBlank() ? "v1" : promptVersion.trim().toLowerCase();
        v = v.startsWith("v") ? v : "v" + v;
        if (!v.equals("v1") && !v.equals("v2")) {
            throw new IllegalStateException("spazia.assistant.prompt-version no publicada: " + promptVersion);
        }
        return v;
    }

    @SuppressWarnings("unchecked")
    private static Tool tool(Map<String, Object> t) {
        return new Tool((String) t.get("id"), (String) t.get("name"), Set.copyOf((List<String>) t.get("roles")),
                (String) t.get("description"), (Map<String, Object>) t.get("input_schema"));
    }

    /** Versión cargada ({@code v1} o {@code v2}). */
    public String version() {
        return version;
    }

    public Optional<Tool> byName(String name) {
        return tools.stream().filter(t -> t.name().equals(name)).findFirst();
    }

    public List<Tool> forRole(String role) {
        return tools.stream().filter(t -> t.roles().contains(role)).toList();
    }

    public List<ModelPort.ToolDefinition> definitions(String role) {
        return forRole(role).stream().map(t -> new ModelPort.ToolDefinition(t.name(), t.description(), t.inputSchema())).toList();
    }
}
