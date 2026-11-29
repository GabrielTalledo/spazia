package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import java.util.Optional;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Cuerpo validado de un boletín (FE-31); la audiencia se guarda como la declaró la persona. */
record NewsletterInput(String title, String body, String audience, NewsletterSchedule schedule, boolean includeBulletin) {

    /** Datos válidos o el primer campo con error. */
    record Parsed(NewsletterInput input, Optional<FieldIssue> issue) {
    }

    static Parsed parse(JsonNode node, JsonMapper json) {
        String field = "title";
        try {
            String title = text(node, "title", 120, "Escribe un título de 120 caracteres como máximo.");
            field = "body";
            String body = text(node, "body", 4000, "Escribe un texto de 4000 caracteres como máximo.");
            field = "audience";
            Broadcasts.parseAudience(node.path("audience"));
            field = "schedule";
            NewsletterSchedule schedule = NewsletterSchedule.parse(node.path("schedule"));
            return new Parsed(new NewsletterInput(title, body, json.writeValueAsString(node.path("audience")), schedule,
                    node.path("include_latest_bulletin").asBoolean(false)), Optional.empty());
        } catch (IllegalArgumentException e) {
            return new Parsed(null, Optional.of(new FieldIssue(field, e.getMessage())));
        }
    }

    /** El cambio parcial se valida completo: lo que no llega conserva el valor guardado. */
    static ObjectNode merge(NewsletterStore.Newsletter current, JsonNode patch, JsonMapper json) {
        ObjectNode merged = json.createObjectNode();
        merged.put("title", current.title()).put("body", current.body())
                .put("include_latest_bulletin", current.includeBulletin());
        merged.set("audience", json.readTree(current.audience()));
        merged.set("schedule", json.valueToTree(NewsletterSchedule.fromCron(current.cron()).view()));
        patch.propertyNames().forEach(name -> merged.set(name, patch.get(name)));
        return merged;
    }

    private static String text(JsonNode node, String field, int max, String message) {
        String value = node.path(field).asString("").trim();
        if (value.isEmpty() || value.length() > max) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}
