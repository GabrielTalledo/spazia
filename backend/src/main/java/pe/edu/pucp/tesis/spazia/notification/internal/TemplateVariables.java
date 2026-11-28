package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/** Variables {@code {{nombre}}} de las plantillas de mensaje, de un conjunto cerrado (SPEC-021 R6, FE-35). */
final class TemplateVariables {

    static final Set<String> ALLOWED =
            Set.of("space_name", "date", "start_time", "end_time", "reason", "alternative_space", "contact");
    private static final Pattern VAR = Pattern.compile("[{][{](.*?)[}][}]");

    /** Error de plantilla con el código estable del contrato. */
    static final class Invalid extends RuntimeException {
        private final String code;
        private final transient List<FieldIssue> issues;

        Invalid(String code, List<FieldIssue> issues) {
            super(code);
            this.code = code;
            this.issues = issues;
        }

        String code() {
            return code;
        }

        List<FieldIssue> issues() {
            return issues;
        }
    }

    private TemplateVariables() {
    }

    /** Variables usadas; falla con {@code unknown_variable} ante una fuera del conjunto. */
    static List<String> used(String... templates) {
        Set<String> names = new LinkedHashSet<>();
        List<FieldIssue> unknown = new ArrayList<>();
        for (String template : templates) {
            Matcher m = VAR.matcher(template);
            while (m.find()) {
                if (ALLOWED.contains(m.group(1))) {
                    names.add(m.group(1));
                } else {
                    unknown.add(new FieldIssue("variables." + m.group(1), "Esta variable no existe."));
                }
            }
        }
        if (!unknown.isEmpty()) {
            throw new Invalid("unknown_variable", unknown);
        }
        return List.copyOf(names);
    }

    /** Valida los valores recibidos: nombres conocidos y textos de 1 a 200 caracteres. */
    static Map<String, String> values(JsonNode node) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (node == null || node.isMissingNode() || node.isNull()) {
            return out;
        }
        List<FieldIssue> bad = new ArrayList<>();
        if (!node.isObject()) {
            throw new Invalid("invalid_variable_value", List.of(new FieldIssue("variables", "Envía las variables como un objeto.")));
        }
        for (String name : node.propertyNames()) {
            JsonNode v = node.path(name);
            if (!ALLOWED.contains(name)) {
                throw new Invalid("unknown_variable", List.of(new FieldIssue("variables." + name, "Esta variable no existe.")));
            }
            if (!v.isString() || v.asString().isBlank() || v.asString().length() > 200) {
                bad.add(new FieldIssue("variables." + name, "Escribe entre 1 y 200 caracteres."));
            } else {
                out.put(name, v.asString());
            }
        }
        if (!bad.isEmpty()) {
            throw new Invalid("invalid_variable_value", bad);
        }
        return out;
    }

    /** Sustituye en texto plano; el escape HTML ocurre al componer el correo. */
    static String render(String template, Map<String, String> values) {
        List<FieldIssue> missing = used(template).stream().filter(n -> !values.containsKey(n))
                .map(n -> new FieldIssue("variables." + n, "Completa este dato.")).toList();
        if (!missing.isEmpty()) {
            throw new Invalid("missing_variable", missing);
        }
        return VAR.matcher(template).replaceAll(m -> Matcher.quoteReplacement(values.get(m.group(1))));
    }
}
