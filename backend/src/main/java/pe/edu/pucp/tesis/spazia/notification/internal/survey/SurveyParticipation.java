package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Registro de quién ya respondió (FE-38, SPEC-026 R10): sin hora ni enlace a lo respondido. Este acceso no conoce las respuestas
 * (R12).
 */
@Component
class SurveyParticipation {

    private final JdbcClient jdbc;

    SurveyParticipation(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Falso si la persona ya había respondido; la clave primaria resuelve dos envíos simultáneos. */
    boolean register(UUID space, UUID survey, UUID user) {
        return jdbc.sql("INSERT INTO survey_participation (survey_id, app_user_id, space_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                .params(survey, user, space).update() == 1;
    }

    Set<UUID> answeredAmong(UUID user, List<UUID> surveys) {
        if (surveys.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT survey_id FROM survey_participation WHERE app_user_id = :user AND survey_id IN (:ids)")
                .param("user", user).param("ids", surveys).query(UUID.class).list());
    }
}
