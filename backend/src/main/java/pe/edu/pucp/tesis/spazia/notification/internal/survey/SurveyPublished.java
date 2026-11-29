package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import java.util.UUID;

/** Una encuesta quedó abierta (FE-38, SPEC-026 §2.2): las personas del espacio reciben el aviso. */
public record SurveyPublished(UUID surveyId, UUID spaceId) {
}
