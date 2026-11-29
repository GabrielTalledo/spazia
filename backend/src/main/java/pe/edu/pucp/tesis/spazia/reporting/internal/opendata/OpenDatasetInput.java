package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Forma de los cuerpos {@code OpenDatasetAdmin} y {@code OpenDatasetPatch} (FE-90, SPEC-030 R17): lo que incumple el esquema,
 * como una granularidad menor que 1 h o k menor que 5, se responde con 400.
 */
final class OpenDatasetInput {

    private static final Set<String> DRAFT_FIELDS = Set.of("slug", "title", "description", "kind", "granularity", "variables",
            "space_ids", "k_min", "license", "from", "to");
    private static final Set<String> PATCH_FIELDS = Set.of("title", "description", "variables", "space_ids", "k_min", "to",
            "status");
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9-]{3,60}$");
    private static final Pattern VARIABLE = Pattern.compile("^[a-z0-9_]{1,40}$");

    private final Map<String, Object> body;
    final List<FieldIssue> issues = new ArrayList<>();

    private OpenDatasetInput(Map<String, Object> body, Set<String> allowed) {
        this.body = body == null ? Map.of() : body;
        this.body.keySet().stream().filter(k -> !allowed.contains(k))
                .forEach(k -> issues.add(new FieldIssue(k, "Campo no admitido.")));
    }

    static OpenDatasetInput draft(Map<String, Object> body) {
        OpenDatasetInput in = new OpenDatasetInput(body, DRAFT_FIELDS);
        List.of("slug", "title", "kind", "granularity", "space_ids", "from").stream().filter(f -> !in.has(f))
                .forEach(f -> in.issues.add(new FieldIssue(f, "Este campo es obligatorio.")));
        return in;
    }

    static OpenDatasetInput patch(Map<String, Object> body) {
        OpenDatasetInput in = new OpenDatasetInput(body, PATCH_FIELDS);
        if (in.body.isEmpty()) {
            in.issues.add(new FieldIssue("body", "Indica al menos un cambio."));
        }
        return in;
    }

    boolean has(String field) {
        return body.containsKey(field);
    }

    String slug() {
        String s = text("slug", 60);
        if (s != null && !SLUG.matcher(s).matches()) {
            issues.add(new FieldIssue("slug", "Usa de 3 a 60 minúsculas, números o guiones."));
        }
        return s;
    }

    String title() {
        String s = text("title", 120);
        if (s != null && s.isBlank()) {
            issues.add(new FieldIssue("title", "Escribe un título."));
        }
        return s;
    }

    String description() {
        return text("description", 1000);
    }

    String choice(String field, Set<String> options) {
        if (!has(field)) {
            return null;
        }
        if (body.get(field) instanceof String s && options.contains(s)) {
            return s;
        }
        issues.add(new FieldIssue(field, "Elige un valor admitido."));
        return null;
    }

    /** Umbral de supresión: entero de 5 o más (tope de la columna {@code smallint}). */
    Integer kMin() {
        if (!has("k_min")) {
            return null;
        }
        if (body.get("k_min") instanceof Integer k && k >= 5 && k <= Short.MAX_VALUE) {
            return k;
        }
        issues.add(new FieldIssue("k_min", "El umbral de supresión debe ser un entero de 5 o más."));
        return null;
    }

    void license() {
        if (has("license") && !"CC-BY-4.0".equals(body.get("license"))) {
            issues.add(new FieldIssue("license", "La licencia admitida es CC-BY-4.0."));
        }
    }

    LocalDate date(String field, boolean nullable) {
        if (!has(field) || (nullable && body.get(field) == null)) {
            return null;
        }
        if (body.get(field) instanceof String s) {
            try {
                return LocalDate.parse(s);
            } catch (DateTimeParseException e) {
                issues.add(new FieldIssue(field, "Indica una fecha válida (AAAA-MM-DD)."));
                return null;
            }
        }
        issues.add(new FieldIssue(field, "Indica una fecha válida (AAAA-MM-DD)."));
        return null;
    }

    List<String> variables() {
        return unique("variables", 0, 50, s -> VARIABLE.matcher(s).matches() ? s : null);
    }

    List<UUID> spaceIds() {
        return unique("space_ids", 1, 20, s -> {
            try {
                return UUID.fromString(s);
            } catch (IllegalArgumentException e) {
                return null;
            }
        });
    }

    private <T> List<T> unique(String field, int min, int max, java.util.function.Function<String, T> parse) {
        if (!has(field)) {
            return null;
        }
        if (body.get(field) instanceof List<?> list && list.size() >= min && list.size() <= max) {
            Set<T> out = new LinkedHashSet<>();
            for (Object item : list) {
                T value = item instanceof String s ? parse.apply(s) : null;
                if (value == null || !out.add(value)) {
                    issues.add(new FieldIssue(field, "La lista tiene un elemento no válido o repetido."));
                    return null;
                }
            }
            return List.copyOf(out);
        }
        issues.add(new FieldIssue(field, "Indica entre " + min + " y " + max + " elementos."));
        return null;
    }

    private String text(String field, int max) {
        if (!has(field)) {
            return null;
        }
        if (body.get(field) instanceof String s && s.length() <= max) {
            return s;
        }
        issues.add(new FieldIssue(field, "Escribe un texto de hasta " + max + " caracteres."));
        return null;
    }
}
