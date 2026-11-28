package pe.edu.pucp.tesis.spazia.shared.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Tabla de operaciones leída del OpenAPI empaquetado: decide rutas anónimas (INV-05) y los
 * parámetros de consulta declarados (R6, R7). El contrato es la única fuente de verdad.
 */
@Component
public class ContractRegistry {

  private static final Set<String> METHODS =
      Set.of("get", "put", "post", "delete", "patch", "head", "options");

  /**
   * Operación del contrato. anonymous: no exige sesión (security vacío o credencial propia);
   * ownCredential: se autentica solo con una credencial propia, sin alternativa de sesión (p. ej. el
   * token firmado de baja, ADR-0020), que valida su controlador; al no usar cookies, tampoco aplica
   * la defensa anti-CSRF. credentialParam: parámetro de consulta donde viaja esa credencial, o null
   * si la operación no tiene una.
   */
  public record Operation(
      boolean anonymous, boolean ownCredential, String credentialParam, Set<String> queryParams) {}

  private final Map<PathPattern, Map<String, Operation>> byPath = new LinkedHashMap<>();

  public ContractRegistry() throws IOException {
    LoaderOptions options = new LoaderOptions();
    options.setCodePointLimit(20_000_000);
    Map<String, Object> root;
    try (InputStream in =
        new ClassPathResource("contract/spazia-api.openapi.yaml").getInputStream()) {
      root = new Yaml(new SafeConstructor(options)).load(in);
    }
    PathPatternParser parser = new PathPatternParser();
    for (Map.Entry<String, Object> path : map(root.get("paths")).entrySet()) {
      Map<String, Object> item = map(path.getValue());
      Map<String, Operation> ops = new LinkedHashMap<>();
      for (Map.Entry<String, Object> e : item.entrySet()) {
        if (METHODS.contains(e.getKey())) {
          ops.put(e.getKey().toUpperCase(), operation(root, item, map(e.getValue())));
        }
      }
      byPath.put(parser.parse(path.getKey()), ops);
    }
  }

  /** Operación que atiende método y ruta, o vacío si el contrato no la declara. */
  public Optional<Operation> match(String method, String path) {
    PathContainer container = PathContainer.parsePath(path);
    return byPath.entrySet().stream()
        .filter(e -> e.getKey().matches(container) && e.getValue().containsKey(method))
        .min((a, b) -> PathPattern.SPECIFICITY_COMPARATOR.compare(a.getKey(), b.getKey()))
        .map(e -> e.getValue().get(method));
  }

  private Operation operation(
      Map<String, Object> root, Map<String, Object> item, Map<String, Object> op) {
    List<Object> all = new ArrayList<>(list(item.get("parameters")));
    all.addAll(list(op.get("parameters")));
    Set<String> query = new HashSet<>();
    for (Object p : all) {
      Map<String, Object> param = resolve(root, map(p));
      if ("query".equals(param.get("in"))) {
        query.add((String) param.get("name"));
      }
    }
    boolean open =
        op.containsKey("security")
            && (list(op.get("security")).isEmpty()
                || list(op.get("security")).stream().anyMatch(s -> map(s).isEmpty()));
    List<String> own =
        list(op.get("security")).stream()
            .map(ContractRegistry::map)
            .filter(s -> !s.isEmpty() && !s.containsKey("session"))
            .flatMap(s -> s.keySet().stream())
            .toList();
    boolean sessionAlternative =
        list(op.get("security")).stream().anyMatch(s -> map(s).containsKey("session"));
    // Solo queda fuera del CSRF de sesión si no admite sesión: con sesión hay credencial ambiental.
    boolean ownCredential = !own.isEmpty() && !sessionAlternative;
    return new Operation(
        open || !own.isEmpty(), ownCredential, queryCredential(root, own), query);
  }

  /** Nombre del parámetro del primer esquema propio que viaja en la consulta (securitySchemes). */
  private String queryCredential(Map<String, Object> root, List<String> schemes) {
    Map<String, Object> declared = map(map(root.get("components")).get("securitySchemes"));
    return schemes.stream()
        .map(name -> map(declared.get(name)))
        .filter(s -> "query".equals(s.get("in")))
        .map(s -> (String) s.get("name"))
        .findFirst()
        .orElse(null);
  }

  private Map<String, Object> resolve(Map<String, Object> root, Map<String, Object> node) {
    Object ref = node.get("$ref");
    if (ref == null) {
      return node;
    }
    Object current = root;
    for (String part : ref.toString().substring(2).split("/")) {
      current = map(current).get(part);
    }
    return map(current);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Object o) {
    return o == null ? Map.of() : (Map<String, Object>) o;
  }

  @SuppressWarnings("unchecked")
  private static List<Object> list(Object o) {
    return o == null ? List.of() : (List<Object>) o;
  }
}
