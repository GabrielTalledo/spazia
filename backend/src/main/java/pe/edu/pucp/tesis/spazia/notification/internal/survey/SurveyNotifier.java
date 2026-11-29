package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;

/**
 * Aviso en la plataforma al publicar una encuesta (FE-38): llega a las personas usuarias del espacio (favoritos y reservas
 * recientes). No usa correo, así que no es un envío masivo que requiera aprobación [SUPUESTO].
 */
@Component
class SurveyNotifier {

    private final JdbcClient jdbc;
    private final Broadcasts broadcasts;
    private final Clock clock;

    SurveyNotifier(JdbcClient jdbc, Broadcasts broadcasts, Clock clock) {
        this.jdbc = jdbc;
        this.broadcasts = broadcasts;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void on(SurveyPublished event) {
        Instant now = clock.instant();
        Set<UUID> audience = broadcasts.audience(event.spaceId(), new Broadcasts.Audience("space_users", null, null), now);
        if (audience.isEmpty()) {
            return;
        }
        List<UUID> readers = jdbc.sql("SELECT app_user_id FROM app_user WHERE role = 'user' AND app_user_id IN (:ids)")
                .param("ids", audience).query(UUID.class).list();
        String title = jdbc.sql("SELECT title FROM survey WHERE space_id = ? AND survey_id = ?")
                .params(event.spaceId(), event.surveyId()).query(String.class).single();
        broadcasts.platform(new Broadcasts.Content(event.spaceId(), "survey", event.surveyId(), "survey_published",
                "Nueva encuesta: " + title, "Tu opinión es anónima.", "/surveys"), readers, now);
    }
}
