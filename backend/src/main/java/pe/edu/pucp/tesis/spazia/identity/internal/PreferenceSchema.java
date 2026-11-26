package pe.edu.pucp.tesis.spazia.identity.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Validador de las preferencias de apariencia contra el esquema {@code PreferenceValues} del OpenAPI empaquetado (FE-95, DLT-021): el
 * contrato es la única fuente de las listas de valores, y un campo desconocido o un valor fuera de la lista se rechaza con su nombre.
 */
@Component
class PreferenceSchema {

    private final Map<String, Object> properties;
    private final List<String> required;
    private final Map<String, Object> defaults;

    @SuppressWarnings("unchecked")
    PreferenceSchema() throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(20_000_000);
        Map<String, Object> root;
        try (InputStream in = new ClassPathResource("contract/spazia-api.openapi.yaml").getInputStream()) {
            root = new Yaml(new SafeConstructor(options)).load(in);
        }
        Map<String, Object> schemas = (Map<String, Object>) ((Map<String, Object>) root.get("components")).get("schemas");
        Map<String, Object> values = (Map<String, Object>) schemas.get("PreferenceValues");
        this.properties = resolveRefs((Map<String, Object>) values.get("properties"), schemas);
        this.required = (List<String>) values.get("required");
        this.defaults = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) schemas.get("Preferences")).get("example")).get("values");
    }

    /** Preajuste «Spazia» (el del ejemplo del contrato) cuando la persona no guardó nada. */
    Map<String, Object> defaults() {
        return defaults;
    }

    List<FieldIssue> validate(JsonNode values) {
        List<FieldIssue> issues = new ArrayList<>();
        if (!values.isObject()) {
            return List.of(new FieldIssue("values", "Debe ser un objeto."));
        }
        for (String name : values.propertyNames()) {
            if (!properties.containsKey(name)) {
                issues.add(new FieldIssue(name, "Este campo no existe."));
            }
        }
        for (String name : required) {
            JsonNode v = values.path(name);
            if (v.isMissingNode() || v.isNull()) {
                issues.add(new FieldIssue(name, "Este campo es obligatorio."));
            } else if (!ok(v, properties.get(name))) {
                issues.add(new FieldIssue(name, "El valor no está entre los permitidos."));
            }
        }
        return issues;
    }

    @SuppressWarnings("unchecked")
    private static boolean ok(JsonNode v, Object def) {
        Map<String, Object> d = (Map<String, Object>) def;
        if (d.containsKey("enum")) {
            return v.isString() && ((List<Object>) d.get("enum")).contains(v.asString());
        }
        if (d.containsKey("const")) {
            return v.isString() && d.get("const").equals(v.asString());
        }
        if (d.containsKey("anyOf")) {
            return ((List<Object>) d.get("anyOf")).stream().anyMatch(o -> ok(v, o));
        }
        return "boolean".equals(d.get("type")) && v.isBoolean();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> resolveRefs(Map<String, Object> props, Map<String, Object> schemas) {
        Map<String, Object> out = new LinkedHashMap<>();
        props.forEach((k, v) -> out.put(k, resolve((Map<String, Object>) v, schemas)));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Object resolve(Map<String, Object> node, Map<String, Object> schemas) {
        if (node.containsKey("$ref")) {
            String ref = (String) node.get("$ref");
            return resolve((Map<String, Object>) schemas.get(ref.substring(ref.lastIndexOf('/') + 1)), schemas);
        }
        if (node.containsKey("anyOf")) {
            Map<String, Object> copy = new LinkedHashMap<>(node);
            copy.put("anyOf", ((List<Object>) node.get("anyOf")).stream().map(o -> resolve((Map<String, Object>) o, schemas)).toList());
            return copy;
        }
        return node;
    }
}
