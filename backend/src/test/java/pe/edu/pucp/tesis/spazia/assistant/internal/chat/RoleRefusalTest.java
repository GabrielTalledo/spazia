package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.assistant.internal.verify.FigureVerifier;

/** Rechazo explícito por rol (INV-05, SPEC-019 R7) y clave de caché que no mezcla preguntas distintas (SPEC-019 R12; CAMBIO-008). */
class RoleRefusalTest {

    private final SystemPrompt prompt = new SystemPrompt("v2");

    @Test
    void roleMarkerBecomesAnUnauthorizedRefusalWithoutFigures() {
        AnswerScreen.Result r = AnswerScreen.screen("[sin_permiso] Hubo 7 alertas esta semana.", ModelPort.StopReason.END_TURN,
                prompt, new FigureVerifier("¿Cuántas alertas hubo?", Instant.now()));

        assertThat(r.refusal()).isEqualTo("unauthorized");
        assertThat(r.layer()).isEqualTo("authorization");
        assertThat(r.text()).isEqualTo(AnswerScreen.UNAUTHORIZED).doesNotContain("7");
    }

    @Test
    void turnContextCarriesTheSessionRole() {
        assertThat(ChatLoop.roleLabel("user")).isEqualTo("persona usuaria");
        assertThat(ChatLoop.roleLabel("operator")).isEqualTo("persona operadora");
        assertThat(ChatLoop.roleLabel("admin")).isEqualTo("persona administradora");
    }

    @Test
    void cacheNormalizationKeepsComparisonSignsAndIgnoresCase() {
        assertThat(FreeText.normalized("¿Minutos con UV > 8?")).isNotEqualTo(FreeText.normalized("¿Minutos con UV < 8?"))
                .isNotEqualTo(FreeText.normalized("¿Minutos con UV 8?"));
        assertThat(FreeText.normalized("¿Cómo está la CANCHA?")).isEqualTo(FreeText.normalized("como esta la cancha"));
    }

    @Test
    void promptDigestIgnoresTheBootCanary() {
        assertThat(new SystemPrompt("v2").digest()).isEqualTo(prompt.digest()).hasSize(12);
        assertThat(new SystemPrompt("v1").digest()).isNotEqualTo(prompt.digest());
    }
}
