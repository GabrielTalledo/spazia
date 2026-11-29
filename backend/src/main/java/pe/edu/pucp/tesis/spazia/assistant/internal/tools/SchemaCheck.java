package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Valida la entrada de una herramienta contra su esquema JSON (capa 4 de entrada; SPEC-019 R3): el modelo no es de confianza. */
public final class SchemaCheck {

    private SchemaCheck() {
    }

    @SuppressWarnings("unchecked")
    public static boolean valid(Map<String, Object> schema, Object value) {
        Object type = schema.get("type");
        if (schema.get("enum") instanceof List<?> allowed && !allowed.contains(value)) {
            return false;
        }
        if ("object".equals(type) || schema.containsKey("properties")) {
            if (!(value instanceof Map<?, ?> map)) {
                return false;
            }
            if (!schema.containsKey("properties")) {
                // Objeto libre (p. ej. {@code params} de T-21): su forma la valida la acción que lo traduce, no el catálogo.
                return true;
            }
            Map<String, Object> properties = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
            if (!map.keySet().containsAll((List<?>) schema.getOrDefault("required", List.of()))) {
                return false;
            }
            return map.entrySet().stream().allMatch(e -> properties.containsKey(e.getKey())
                    && valid((Map<String, Object>) properties.get(e.getKey()), e.getValue()));
        }
        if ("array".equals(type)) {
            return value instanceof List<?> list
                    && list.size() >= number(schema, "minItems", 0) && list.size() <= number(schema, "maxItems", 100)
                    && list.stream().allMatch(v -> valid((Map<String, Object>) schema.get("items"), v));
        }
        if ("string".equals(type)) {
            return value instanceof String s && validString(schema, s);
        }
        if ("integer".equals(type) || "number".equals(type)) {
            if (!(value instanceof Number n) || "integer".equals(type) && n.doubleValue() != Math.rint(n.doubleValue())) {
                return false;
            }
            return n.doubleValue() >= number(schema, "minimum", -Double.MAX_VALUE)
                    && n.doubleValue() <= number(schema, "maximum", Double.MAX_VALUE);
        }
        return !"boolean".equals(type) || value instanceof Boolean;
    }

    private static boolean validString(Map<String, Object> schema, String s) {
        if (s.length() > number(schema, "maxLength", 500)) {
            return false;
        }
        if (schema.get("pattern") instanceof String p && !Pattern.compile(p).matcher(s).find()) {
            return false;
        }
        try {
            if ("date".equals(schema.get("format"))) {
                LocalDate.parse(s);
            }
            if ("uuid".equals(schema.get("format"))) {
                UUID.fromString(s);
            }
        } catch (DateTimeParseException | IllegalArgumentException e) {
            return false;
        }
        return true;
    }

    private static double number(Map<String, Object> schema, String key, double fallback) {
        return schema.get(key) instanceof Number n ? n.doubleValue() : fallback;
    }
}
