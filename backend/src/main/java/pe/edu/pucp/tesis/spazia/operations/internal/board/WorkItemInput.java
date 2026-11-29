package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Lectura y validación de los cuerpos JSON del tablero y las incidencias (esquemas del contrato). */
public final class WorkItemInput {

    public static final int MAX_CHECKS = 30;
    private static final Set<String> PRIORITIES = Set.of("low", "medium", "high");
    private static final Set<String> STATUSES = Set.of("todo", "in_progress", "done");

    private WorkItemInput() {
    }

    /** El cuerpo debe ser un objeto sin campos ajenos. */
    public static void object(JsonNode body, Set<String> fields) {
        if (body == null || !body.isObject()) {
            throw BoardException.invalid("body", "El cuerpo debe ser un objeto.");
        }
        body.propertyNames().forEach(name -> {
            if (!fields.contains(name)) {
                throw BoardException.invalid(name, "Este campo no se admite.");
            }
        });
    }

    /** Texto recortado entre {@code min} y {@code max} caracteres. */
    public static String text(JsonNode node, String field, int min, int max) {
        if (node != null && node.isString()) {
            String value = node.asString().strip();
            int length = value.codePointCount(0, value.length());
            if (value.indexOf(0) < 0 && length >= min && length <= max) {
                return value;
            }
        }
        throw BoardException.invalid(field, "Escribe entre " + min + " y " + max + " caracteres.");
    }

    public static String priority(JsonNode node) {
        if (node != null && node.isString() && PRIORITIES.contains(node.asString())) {
            return node.asString();
        }
        throw BoardException.invalid("priority", "Elige una prioridad baja, media o alta.");
    }

    public static String status(JsonNode node) {
        if (node != null && node.isString() && STATUSES.contains(node.asString())) {
            return node.asString();
        }
        throw BoardException.invalid("status", "Elige por hacer, en curso o hecho.");
    }

    /** Identificador o nulo. */
    public static UUID uuid(JsonNode node, String field) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            return UUID.fromString(node.asString(""));
        } catch (IllegalArgumentException e) {
            throw BoardException.invalid(field, "El identificador no es válido.");
        }
    }

    /** Fecha AAAA-MM-DD o nulo. */
    public static LocalDate date(JsonNode node, String field) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            return LocalDate.parse(node.asString(""));
        } catch (DateTimeParseException e) {
            throw BoardException.invalid(field, "Indica la fecha con el formato AAAA-MM-DD.");
        }
    }

    /** Rótulos de la lista de verificación: hasta 30, de 1 a 120 caracteres. */
    public static List<String> checks(JsonNode node, String field) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > MAX_CHECKS) {
            throw BoardException.invalid(field, "La lista admite hasta " + MAX_CHECKS + " puntos.");
        }
        List<String> labels = new ArrayList<>();
        node.forEach(item -> labels.add(text(item, field, 1, 120)));
        return labels;
    }
}
