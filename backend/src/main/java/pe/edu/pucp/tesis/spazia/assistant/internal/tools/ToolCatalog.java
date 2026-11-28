package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Catálogo versionado de herramientas, generado desde los esquemas Tool* del contrato (FE-74, SPEC-019 R1). */
@Component
public class ToolCatalog {

    /** Definición de una herramienta con los roles que la pueden usar. */
    public record Tool(String id, String name, Set<String> roles, String description, Map<String, Object> inputSchema) {
    }

    private final List<Tool> tools;

    @SuppressWarnings("unchecked")
    ToolCatalog(JsonMapper mapper) {
        try (InputStream in = new ClassPathResource("assistant/prompts/tools.v1.json").getInputStream()) {
            List<Map<String, Object>> raw = mapper.readValue(in, new TypeReference<>() {
            });
            tools = raw.stream().map(t -> new Tool((String) t.get("id"), (String) t.get("name"),
                    Set.copyOf((List<String>) t.get("roles")), (String) t.get("description"),
                    (Map<String, Object>) t.get("input_schema"))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
