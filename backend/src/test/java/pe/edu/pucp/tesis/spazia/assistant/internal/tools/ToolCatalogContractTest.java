package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** tools.v1.json coincide con los esquemas Tool* del contrato y ofrece por rol solo lo suyo (SPEC-019 R1, §2.1). */
class ToolCatalogContractTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Set<String> USER_TOOLS = Set.of("T-01", "T-02", "T-03", "T-04", "T-05", "T-06", "T-07", "T-19");

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> contractTools() throws IOException {
        try (InputStream in = Files.newInputStream(Path.of("..", "contracts", "openapi", "spazia-api.openapi.yaml"))) {
            Map<String, Object> root = new Yaml().load(in);
            Map<String, Object> schemas = (Map<String, Object>) ((Map<String, Object>) root.get("components")).get("schemas");
            return schemas.values().stream().map(s -> (Map<String, Object>) s).filter(s -> s.containsKey("x-tool-name"))
                    .collect(Collectors.toMap(s -> (String) s.get("x-tool-name"), s -> s));
        }
    }

    @Test
    void catalogMatchesTheContractSchemas() throws IOException {
        Map<String, Map<String, Object>> contract = contractTools();
        ToolCatalog catalog = new ToolCatalog(MAPPER);

        for (String role : List.of("user", "operator", "admin")) {
            for (ToolCatalog.Tool tool : catalog.forRole(role)) {
                Map<String, Object> schema = contract.get(tool.name());
                assertThat(schema).as(tool.name()).isNotNull();
                assertThat(tool.id()).isEqualTo(schema.get("x-tool-id"));
                assertThat(tool.description()).isEqualTo(schema.get("description"));
                Map<String, Object> input = new LinkedHashMap<>(schema);
                input.keySet().removeIf(k -> k.startsWith("x-") || k.equals("description"));
                JsonNode expected = MAPPER.valueToTree(input);
                JsonNode actual = MAPPER.valueToTree(tool.inputSchema());
                assertThat(actual).as(tool.name()).isEqualTo(expected);
            }
        }
    }

    @Test
    void eachRoleGetsOnlyItsTools() {
        ToolCatalog catalog = new ToolCatalog(MAPPER);

        assertThat(catalog.forRole("user").stream().map(ToolCatalog.Tool::id).collect(Collectors.toSet())).isEqualTo(USER_TOOLS);
        for (String role : List.of("operator", "admin")) {
            Set<String> ids = catalog.forRole(role).stream().map(ToolCatalog.Tool::id).collect(Collectors.toSet());
            assertThat(ids).hasSize(20).contains("T-17", "T-20").doesNotContain("T-21");
        }
    }
}
