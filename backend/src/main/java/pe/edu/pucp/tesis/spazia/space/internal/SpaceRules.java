package pe.edu.pucp.tesis.spazia.space.internal;

import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/** Validación del cuerpo {@code SpaceWrite} (FE-80, DLT-007): capacidad obligatoria, horario, zona horaria y estado válidos. */
public final class SpaceRules {

    static final Set<String> KINDS = Set.of("court", "slab", "park", "pool", "other");
    static final Set<String> STATUSES = Set.of("draft", "active", "archived");
    private static final Set<String> DAYS = Set.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");
    private static final int MAX_CAPACITY = 100_000;

    private SpaceRules() {
    }

    /** {@code create} exige nombre, tipo, capacidad y zona horaria; en una edición parcial solo se validan los campos presentes. */
    public static List<FieldIssue> validate(JsonNode b, boolean create) {
        List<FieldIssue> issues = new ArrayList<>();
        if (b == null || !b.isObject()) {
            issues.add(new FieldIssue("body", "El cuerpo debe ser un objeto."));
            return issues;
        }
        if (present(b, "name", create) && !(b.path("name").isString() && b.get("name").asString().strip().length() >= 1
                && b.get("name").asString().strip().length() <= 80)) {
            issues.add(new FieldIssue("name", "El nombre debe tener entre 1 y 80 caracteres."));
        }
        if (present(b, "kind", create) && !(b.path("kind").isString() && KINDS.contains(b.get("kind").asString()))) {
            issues.add(new FieldIssue("kind", "El tipo debe ser cancha, losa, parque, piscina u otro."));
        }
        if (present(b, "capacity", create) && !(b.path("capacity").isInt() && b.get("capacity").asInt() >= 1
                && b.get("capacity").asInt() <= MAX_CAPACITY)) {
            issues.add(new FieldIssue("capacity", "La capacidad debe ser un número entero de 1 a " + MAX_CAPACITY + "."));
        }
        if (present(b, "timezone", create) && !validZone(b.path("timezone"))) {
            issues.add(new FieldIssue("timezone", "La zona horaria debe ser un identificador válido, por ejemplo America/Lima."));
        }
        if (b.has("opening_hours") && !validHours(b.get("opening_hours"))) {
            issues.add(new FieldIssue("opening_hours",
                    "El horario va por día (mon a sun) con intervalos [\"HH:MM\", \"HH:MM\"] ordenados y sin solaparse."));
        }
        JsonNode d = b.get("description");
        if (d != null && !d.isNull() && !(d.isString() && d.asString().length() <= 2000)) {
            issues.add(new FieldIssue("description", "La descripción debe ser texto de hasta 2000 caracteres."));
        }
        if (b.has("public_data_enabled") && !b.get("public_data_enabled").isBoolean()) {
            issues.add(new FieldIssue("public_data_enabled", "Indica si los datos son públicos."));
        }
        if (b.has("status") && !(b.get("status").isString() && STATUSES.contains(b.get("status").asString()))) {
            issues.add(new FieldIssue("status", "El estado debe ser borrador, activo o archivado."));
        }
        return issues;
    }

    private static boolean present(JsonNode b, String field, boolean create) {
        return create || b.has(field);
    }

    private static boolean validZone(JsonNode n) {
        if (!n.isString()) {
            return false;
        }
        try {
            ZoneId.of(n.asString());
            return n.asString().contains("/") || "UTC".equals(n.asString());
        } catch (DateTimeException e) {
            return false;
        }
    }

    private static boolean validHours(JsonNode h) {
        if (!h.isObject()) {
            return false;
        }
        for (var e : h.properties()) {
            if (!DAYS.contains(e.getKey()) || !e.getValue().isArray()) {
                return false;
            }
            LocalTime previousEnd = LocalTime.MIN;
            for (JsonNode pair : e.getValue()) {
                LocalTime from = pair.isArray() && pair.size() == 2 ? time(pair.get(0)) : null;
                LocalTime to = pair.isArray() && pair.size() == 2 ? time(pair.get(1)) : null;
                if (from == null || to == null || !from.isBefore(to) || from.isBefore(previousEnd)) {
                    return false;
                }
                previousEnd = to;
            }
        }
        return true;
    }

    private static LocalTime time(JsonNode n) {
        if (!n.isString()) {
            return null;
        }
        String s = n.asString();
        try {
            return "24:00".equals(s) ? LocalTime.MAX : s.matches("[0-9]{2}:[0-9]{2}") ? LocalTime.parse(s) : null;
        } catch (DateTimeException e) {
            return null;
        }
    }
}
