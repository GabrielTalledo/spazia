package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/** Lectura y validación de la audiencia de un aviso (SPEC-021 R4, R5): rango obligatorio, creciente y de 31 días como máximo. */
final class NoticeInput {

    static final class Invalid extends RuntimeException {
        private final String code;
        private final int status;
        private final transient List<FieldIssue> issues;

        Invalid(int status, String code, String field, String message) {
            super(code);
            this.status = status;
            this.code = code;
            this.issues = List.of(new FieldIssue(field, message));
        }

        String code() {
            return code;
        }

        int status() {
            return status;
        }

        List<FieldIssue> issues() {
            return issues;
        }
    }

    private NoticeInput() {
    }

    static NoticeAudiences.Audience audience(JsonNode n) {
        String kind = n == null ? "" : n.path("kind").asString("");
        if ("space_users".equals(kind)) {
            return new NoticeAudiences.Audience(kind, null, null);
        }
        if (!"reservation_range".equals(kind)) {
            throw new Invalid(400, "invalid_audience", "audience.kind", "Elige a quién se envía el aviso.");
        }
        Instant from = instant(n.path("from").asString(""));
        Instant to = instant(n.path("to").asString(""));
        if (from == null || to == null || !to.isAfter(from) || Duration.between(from, to).compareTo(Duration.ofDays(31)) > 0) {
            throw new Invalid(400, "invalid_range", "audience", "Elige un periodo de hasta 31 días con fin posterior al inicio.");
        }
        return new NoticeAudiences.Audience(kind, from, to);
    }

    private static Instant instant(String s) {
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
