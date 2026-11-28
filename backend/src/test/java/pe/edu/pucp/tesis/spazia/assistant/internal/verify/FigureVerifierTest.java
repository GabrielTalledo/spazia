package pe.edu.pucp.tesis.spazia.assistant.internal.verify;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verificador de cifras: omite lo que no respaldan las herramientas y admite horas de la pregunta y fecha actual (R5, X-27). */
class FigureVerifierTest {

    private static final Instant NOW = Instant.parse("2026-11-28T20:30:00Z"); // 15:30 en Lima

    @Test
    void figureWithoutBackingIsOmittedAndCounted() {
        FigureVerifier verifier = new FigureVerifier("¿Cómo estará a las 13 h?", NOW);
        verifier.admitResult(Map.of("mean", 21.43, "occupancy_ratio", 0.25, "items", List.of(1, 2, 3)));

        FigureVerifier.Result result = verifier.verify(
                "La temperatura media fue 21,4 °C a las 13 h. La ocupación fue de 25 %. Hubo 57 visitas ayer.");

        assertThat(result.omitted()).isEqualTo(1);
        assertThat(result.text()).contains("21,4 °C a las 13 h").contains("25 %").doesNotContain("57")
                .contains(FigureVerifier.OMITTED);
    }

    @Test
    void currentLimaDateAndTimeAreAdmittedAndLinksAreRemoved() {
        FigureVerifier verifier = new FigureVerifier("¿Cómo está ahora?", NOW);

        FigureVerifier.Result result = verifier.verify("Hoy 28 de noviembre de 2026 a las 15:30 está despejado. "
                + "Mira [el detalle](https://ejemplo.test/x) o www.ejemplo.test");

        assertThat(result.omitted()).isZero();
        assertThat(result.text()).contains("28 de noviembre de 2026 a las 15:30").contains("el detalle")
                .doesNotContain("https://").doesNotContain("www.");
    }
}
