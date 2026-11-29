package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Lectura validada de un cuerpo JSON: acumula un {@link FieldIssue} por campo inválido y {@link #check()} responde 400 con todos.
 * Un campo ausente toma el valor de respaldo; sin respaldo ({@code null}) es obligatorio.
 */
public final class RequestFields {

    private final JsonNode body;
    private final List<FieldIssue> issues = new ArrayList<>();

    public RequestFields(JsonNode body) {
        this.body = body;
    }

    public boolean has(String field) {
        return body.has(field);
    }

    public Instant instant(String field, Instant fallback) {
        JsonNode n = body.path(field);
        if (n.isMissingNode() && fallback != null) {
            return fallback;
        }
        if (!n.isString()) {
            reject(field, "Indica la fecha y hora.");
            return null;
        }
        return BookingViews.instant(n.asString(), field, issues);
    }

    /** Texto de {@code min} a {@code max} caracteres. */
    public String text(String field, String fallback, int min, int max) {
        JsonNode n = body.path(field);
        if (n.isMissingNode() && fallback != null) {
            return fallback;
        }
        String value = n.isString() ? n.asString().strip() : null;
        if (value == null || value.length() < min || value.length() > max) {
            reject(field, "Escribe un texto de " + min + " a " + max + " caracteres.");
        }
        return value;
    }

    public boolean bool(String field, Boolean fallback) {
        JsonNode n = body.path(field);
        if (n.isMissingNode() && fallback != null) {
            return fallback;
        }
        if (!n.isBoolean()) {
            reject(field, "Indica sí o no.");
            return false;
        }
        return n.asBoolean();
    }

    public int integer(String field, Integer fallback, int min, int max) {
        JsonNode n = body.path(field);
        if (n.isMissingNode() && fallback != null) {
            return fallback;
        }
        if (!n.isInt() || n.asInt() < min || n.asInt() > max) {
            reject(field, "Indica un número entero entre " + min + " y " + max + ".");
            return min;
        }
        return n.asInt();
    }

    public void reject(String field, String message) {
        issues.add(new FieldIssue(field, message));
    }

    public void check() {
        if (!issues.isEmpty()) {
            throw new BookingException(400, null, null, List.copyOf(issues));
        }
    }
}
