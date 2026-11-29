package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/** Validación del cuerpo {@code MaintenancePlanItem} del contrato (FE-18); {@code plan_item_id} es de solo lectura y se ignora. */
final class MaintenancePlanRules {

    private static final Set<String> FIELDS = Set.of("plan_item_id", "space_id", "title", "description", "asset", "every_days",
            "next_due", "active", "priority", "checks");
    private static final Set<String> PRIORITIES = Set.of("low", "medium", "high");

    private MaintenancePlanRules() {
    }

    /** {@code spaceId} es el ámbito de la ruta: nulo en la global, la única que admite {@code space_id} nulo. */
    static List<FieldIssue> check(JsonNode b, UUID spaceId) {
        if (b == null || !b.isObject()) {
            return List.of(new FieldIssue("body", "El cuerpo debe ser un objeto."));
        }
        List<FieldIssue> issues = new ArrayList<>();
        b.propertyNames().forEach(k -> {
            if (!FIELDS.contains(k)) {
                issues.add(new FieldIssue(k, "Este campo no se admite."));
            }
        });
        JsonNode space = b.get("space_id");
        if (space != null && (spaceId == null ? !space.isNull() : !spaceId.toString().equalsIgnoreCase(space.asString("")))) {
            issues.add(new FieldIssue("space_id", spaceId == null
                    ? "El plan general no lleva espacio; usa el plan de ese espacio."
                    : "El espacio no coincide con el de la dirección."));
        }
        if (!text(b.get("title"), 120) || b.get("title").asString().isBlank()) {
            issues.add(new FieldIssue("title", "El título debe tener entre 1 y 120 caracteres."));
        }
        if (b.has("description") && !text(b.get("description"), 1000)) {
            issues.add(new FieldIssue("description", "La descripción admite hasta 1000 caracteres."));
        }
        if (b.has("asset") && !text(b.get("asset"), 120)) {
            issues.add(new FieldIssue("asset", "El activo admite hasta 120 caracteres."));
        }
        JsonNode every = b.get("every_days");
        if (every == null || !every.isInt() || every.asInt() < 1 || every.asInt() > 366) {
            issues.add(new FieldIssue("every_days", "La frecuencia debe estar entre 1 y 366 días."));
        }
        if (!date(b.path("next_due").asString(""))) {
            issues.add(new FieldIssue("next_due", "Indica la próxima fecha con el formato AAAA-MM-DD."));
        }
        if (!b.path("active").isBoolean()) {
            issues.add(new FieldIssue("active", "Indica si la tarea está activa."));
        }
        if (b.has("priority") && !PRIORITIES.contains(b.get("priority").asString(""))) {
            issues.add(new FieldIssue("priority", "Elige una prioridad baja, media o alta."));
        }
        if (b.has("checks") && !checklist(b.get("checks"))) {
            issues.add(new FieldIssue("checks", "La lista admite hasta 30 puntos de 1 a 120 caracteres."));
        }
        return issues;
    }

    private static boolean checklist(JsonNode n) {
        return n.isArray() && n.size() <= 30 && n.valueStream().allMatch(c -> text(c, 120) && !c.asString().isBlank());
    }

    private static boolean text(JsonNode n, int max) {
        if (n == null || !n.isString()) {
            return false;
        }
        String s = n.asString();
        return s.indexOf(0) < 0 && s.codePointCount(0, s.length()) <= max;
    }

    private static boolean date(String text) {
        try {
            return text.matches("\\d{4}-\\d{2}-\\d{2}") && LocalDate.parse(text) != null;
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
