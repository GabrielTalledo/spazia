package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Validación de una encuesta breve y de sus respuestas (FE-38, SPEC-026 R9 y R10): de 1 a 5 preguntas de opción única (2 a 6
 * opciones) o de escala de 1 a 5; al responder, todas son obligatorias.
 */
final class SurveyInput {

    static final int MAX_QUESTIONS = 5;
    static final String QUESTION = "survey_question_invalid";
    static final String ANSWER = "answer_invalid";
    private static final Set<String> QUESTION_FIELDS = Set.of("kind", "prompt", "options", "question_id");

    record Question(UUID id, String kind, String prompt, List<String> options) {

        boolean scale() {
            return "scale".equals(kind);
        }

        /** Cantidad de valores posibles: las opciones o los cinco puntos de la escala. */
        int choices() {
            return scale() ? 5 : options.size();
        }
    }

    /** Petición no válida: código estable del contrato (puede ser nulo), campo y mensaje para la persona. */
    static final class Invalid extends RuntimeException {
        final String code;
        final String field;

        Invalid(String code, String field, String message) {
            super(message);
            this.code = code;
            this.field = field;
        }
    }

    private SurveyInput() {
    }

    static void fields(JsonNode body, Set<String> allowed) {
        if (body == null || !body.isObject()) {
            throw new Invalid(null, "body", "Envía los datos como un objeto.");
        }
        body.propertyNames().stream().filter(f -> !allowed.contains(f)).findFirst().ifPresent(f -> {
            throw new Invalid(null, f, "Campo no admitido.");
        });
    }

    static String title(JsonNode node) {
        String title = node.asString("").trim();
        if (title.isEmpty() || title.length() > 120) {
            throw new Invalid(null, "title", "Escribe un título de 120 caracteres como máximo.");
        }
        return title;
    }

    static List<Question> questions(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) {
            throw new Invalid(QUESTION, "questions", "Agrega al menos una pregunta.");
        }
        if (node.size() > MAX_QUESTIONS) {
            throw new Invalid("survey_too_long", "questions", "Una encuesta admite como máximo 5 preguntas.");
        }
        List<Question> out = new ArrayList<>();
        for (JsonNode q : node) {
            out.add(question(q, "questions[" + out.size() + "]"));
        }
        return out;
    }

    private static Question question(JsonNode q, String field) {
        if (!q.isObject() || q.propertyNames().stream().anyMatch(f -> !QUESTION_FIELDS.contains(f))) {
            throw new Invalid(QUESTION, field, "La pregunta tiene datos no admitidos.");
        }
        String kind = q.path("kind").asString("");
        String prompt = q.path("prompt").asString("").trim();
        if (!kind.equals("single_choice") && !kind.equals("scale")) {
            throw new Invalid(QUESTION, field + ".kind", "Elige opción única o escala.");
        }
        if (prompt.isEmpty() || prompt.length() > 200) {
            throw new Invalid(QUESTION, field + ".prompt", "Escribe una pregunta de 200 caracteres como máximo.");
        }
        List<String> options = new ArrayList<>();
        for (JsonNode o : q.path("options")) {
            options.add(o.asString("").trim());
        }
        if (kind.equals("scale")) {
            if (q.has("options")) {
                throw new Invalid(QUESTION, field + ".options", "Una pregunta de escala no lleva opciones.");
            }
            return new Question(UUID.randomUUID(), kind, prompt, null);
        }
        if (options.size() < 2 || options.size() > 6 || options.stream().anyMatch(o -> o.isEmpty() || o.length() > 80)) {
            throw new Invalid(QUESTION, field + ".options", "Escribe de 2 a 6 opciones de 80 caracteres como máximo.");
        }
        return new Question(UUID.randomUUID(), kind, prompt, options);
    }

    /** Plazo opcional; si llega, debe estar en el futuro. */
    static Instant closesAt(JsonNode node, Instant now) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        Instant at;
        try {
            at = OffsetDateTime.parse(node.asString("")).toInstant();
        } catch (DateTimeParseException e) {
            throw new Invalid(null, "closes_at", "Indica una fecha y hora válidas.");
        }
        if (!at.isAfter(now)) {
            throw new Invalid(null, "closes_at", "El cierre debe ser una fecha futura.");
        }
        return at;
    }

    /** Respuestas por pregunta: índice de la opción o punto de la escala. Exige exactamente una por pregunta. */
    static Map<String, Integer> answers(JsonNode node, List<Question> questions) {
        Map<UUID, Question> byId = new HashMap<>();
        questions.forEach(q -> byId.put(q.id(), q));
        if (!node.isArray() || node.size() != questions.size()) {
            throw new Invalid(ANSWER, "answers", "Responde todas las preguntas.");
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (JsonNode a : node) {
            Question q = byId.remove(uuid(a.path("question_id")));
            if (q == null) {
                throw new Invalid(ANSWER, "answers", "Responde cada pregunta una sola vez.");
            }
            String field = q.scale() ? "scale_value" : "option_index";
            JsonNode value = a.path(field);
            int min = q.scale() ? 1 : 0;
            int max = min + q.choices() - 1;
            if (a.size() != 2 || !value.isIntegralNumber() || value.asLong() < min || value.asLong() > max) {
                throw new Invalid(ANSWER, "answers", "Hay una respuesta que no corresponde a su pregunta.");
            }
            out.put(q.id().toString(), value.asInt());
        }
        return out;
    }

    private static UUID uuid(JsonNode node) {
        try {
            return UUID.fromString(node.asString(""));
        } catch (IllegalArgumentException e) {
            throw new Invalid(ANSWER, "answers", "Hay una pregunta que no pertenece a la encuesta.");
        }
    }
}
