package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Aplica una plantilla del mismo espacio a un aviso, al crearlo o al editar su borrador (SPEC-021 R6, FE-35): título y cuerpo salen de
 * la plantilla con las variables completas y dentro de su largo.
 */
@Component
class NoticeTemplates {

    private final JdbcClient jdbc;

    NoticeTemplates(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Plantilla y variables de un aviso; {@code title} y {@code body} son nulos si no hay plantilla que los redacte. */
    record Draft(UUID template, Map<String, String> variables, String title, String body) {
    }

    /** Lo que el cambio no envía se conserva; quitar la plantilla sin enviar variables las vacía. */
    Draft change(UUID space, JsonNode body, Map<String, Object> current) {
        UUID template = !body.has("template_id") ? (UUID) current.get("template_id")
                : body.path("template_id").isNull() ? null : id(body.path("template_id"));
        boolean cleared = body.has("template_id") && template == null;
        JsonNode variables = body.has("variables") ? body.path("variables") : cleared ? null : (JsonNode) current.get("variables");
        return draft(space, template, TemplateVariables.values(variables));
    }

    Draft draft(UUID space, UUID template, Map<String, String> variables) {
        if (template == null) {
            return new Draft(null, variables, null, null);
        }
        String[] parts = jdbc.sql(
                        "SELECT title_template, body_template FROM message_template WHERE space_id = ? AND message_template_id = ?")
                .params(space, template).query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)}).optional()
                .orElseThrow(NoticeTemplates::unknown);
        return new Draft(template, variables, limit(TemplateVariables.render(parts[0], variables), 120, "title"),
                limit(TemplateVariables.render(parts[1], variables), 2000, "body"));
    }

    static UUID id(JsonNode value) {
        try {
            return UUID.fromString(value.asString(""));
        } catch (IllegalArgumentException e) {
            throw unknown();
        }
    }

    private static NoticeInput.Invalid unknown() {
        return new NoticeInput.Invalid(400, "unknown_template", "template_id", "La plantilla no existe.");
    }

    private static String limit(String value, int max, String field) {
        if (value.isBlank() || value.length() > max) {
            throw new NoticeInput.Invalid(400, "invalid_variable_value", field, "El texto resultante supera " + max + " caracteres.");
        }
        return value;
    }
}
