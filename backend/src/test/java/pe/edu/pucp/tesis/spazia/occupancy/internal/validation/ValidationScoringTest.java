package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SPEC-024 R11 y R12 (FE-69): error de la sesión y cobertura de la campaña. */
class ValidationScoringTest {

    @Test
    @DisplayName("R11: error absoluto y relativo por zona contra el conteo manual")
    void sessionError() {
        var s = ValidationScoring.session(Map.of("a", 10.0, "b", 4.0), Map.of("a", 8, "b", 4));
        assertThat(s.mae()).isEqualTo(1.0);
        assertThat(s.mape()).isEqualTo(0.125);
        assertThat(s.coverage()).isEqualTo(1.0);
        assertThat(ValidationScoring.session(Map.of("a", 10.0), Map.of()).mae()).isNull();
    }

    @Test
    @DisplayName("R12: 3 sesiones, 2 con conteo manual, cobertura de 2/3")
    void campaignCoverage() {
        assertThat(ValidationScoring.campaignCoverage(2, 3)).isEqualTo(0.6667);
        assertThat(ValidationScoring.campaignCoverage(0, 0)).isZero();
    }
}
