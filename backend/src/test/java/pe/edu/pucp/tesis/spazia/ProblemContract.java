package pe.edu.pucp.tesis.spazia;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/** Lee el OpenAPI desde contracts/ y valida cuerpos contra su esquema Problem (CP-02). */
final class ProblemContract {

  static final Path OPENAPI = Path.of("..", "contracts", "openapi", "spazia-api.openapi.yaml");

  private ProblemContract() {}

  @SuppressWarnings("unchecked")
  static Map<String, Object> load() throws IOException {
    try (InputStream in = Files.newInputStream(OPENAPI)) {
      return new Yaml().load(in);
    }
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> problemSchema(Map<String, Object> root) {
    Map<String, Object> components = (Map<String, Object>) root.get("components");
    return (Map<String, Object>) ((Map<String, Object>) components.get("schemas")).get("Problem");
  }

  /** Valida requeridos, tipos y rangos del subconjunto de JSON Schema que usa Problem. */
  @SuppressWarnings("unchecked")
  static void assertValid(Map<String, Object> schema, JsonNode node) {
    String type = (String) schema.get("type");
    if ("object".equals(type)) {
      assertThat(node.isObject()).isTrue();
      for (String required : (List<String>) schema.getOrDefault("required", List.of())) {
        assertThat(node.has(required)).as("campo requerido " + required).isTrue();
      }
      Map<String, Object> props = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
      for (var entry : props.entrySet()) {
        if (node.has(entry.getKey())) {
          assertValid((Map<String, Object>) entry.getValue(), node.get(entry.getKey()));
        }
      }
    } else if ("array".equals(type)) {
      assertThat(node.isArray()).isTrue();
      node.forEach(item -> assertValid((Map<String, Object>) schema.get("items"), item));
    } else if ("integer".equals(type)) {
      assertThat(node.isIntegralNumber()).isTrue();
      if (schema.get("minimum") != null) {
        assertThat(node.asInt()).isGreaterThanOrEqualTo((Integer) schema.get("minimum"));
      }
      if (schema.get("maximum") != null) {
        assertThat(node.asInt()).isLessThanOrEqualTo((Integer) schema.get("maximum"));
      }
    } else if ("string".equals(type)) {
      assertThat(node.isTextual()).isTrue();
    }
  }
}
