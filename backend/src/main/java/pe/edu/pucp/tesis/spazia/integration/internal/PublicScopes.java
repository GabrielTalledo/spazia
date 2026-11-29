package pe.edu.pucp.tesis.spazia.integration.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Alcance que exige cada operación de la API pública (SPEC-022 R5), leído de {@code x-scopes} del contrato {@code public-api}
 * empaquetado: el contrato es la única fuente y una operación nueva no queda abierta por olvido.
 */
@Component
class PublicScopes {

    /** Operación del contrato: alcances exigidos y parámetros de consulta declarados. */
    record Operation(Set<String> scopes, Set<String> queryParams) {
    }

    private final Map<PathPattern, Map<String, Operation>> byPath = new LinkedHashMap<>();

    PublicScopes() throws IOException {
        // La fachada SensorThings (SPEC-030 R14) comparte la clave, el alcance y la cuota: sus rutas se cargan igual.
        for (String file : List.of("contract/public-api.openapi.yaml", "contract/sensorthings.openapi.yaml")) {
            load(file);
        }
    }

    private void load(String file) throws IOException {
        Map<String, Object> root;
        try (InputStream in = new ClassPathResource(file).getInputStream()) {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
        }
        Map<String, Object> params = map(map(root.get("components")).get("parameters"));
        PathPatternParser parser = new PathPatternParser();
        for (Map.Entry<String, Object> path : map(root.get("paths")).entrySet()) {
            Map<String, Operation> ops = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : map(path.getValue()).entrySet()) {
                Map<String, Object> op = map(e.getValue());
                Set<String> scopes = list(op.get("x-scopes")).stream().map(Object::toString).collect(Collectors.toSet());
                Set<String> query = list(op.get("parameters")).stream().map(p -> resolve(params, map(p)))
                        .filter(p -> "query".equals(p.get("in"))).map(p -> (String) p.get("name")).collect(Collectors.toSet());
                ops.put(e.getKey().toUpperCase(), new Operation(scopes, query));
            }
            byPath.put(parser.parse(path.getKey()), ops);
        }
    }

    /** Vacío si el contrato no declara esa ruta con ese método; el llamador la deniega. */
    Optional<Operation> match(String method, PathContainer container) {
        return byPath.entrySet().stream().filter(e -> e.getKey().matches(container) && e.getValue().containsKey(method))
                .findFirst().map(e -> e.getValue().get(method));
    }

    private static Map<String, Object> resolve(Map<String, Object> params, Map<String, Object> node) {
        Object ref = node.get("$ref");
        if (ref == null) {
            return node;
        }
        String name = ref.toString().substring(ref.toString().lastIndexOf('/') + 1);
        return map(params.get(name));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return o instanceof List<?> l ? (List<Object>) l : List.of();
    }
}
