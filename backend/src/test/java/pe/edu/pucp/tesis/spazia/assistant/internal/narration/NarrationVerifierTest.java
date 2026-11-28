package pe.edu.pucp.tesis.spazia.assistant.internal.narration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Narration;

/** SPEC-020 R4 y T4 (DLT-019): el verificador marca cada cifra con su hecho o como no verificada, sin alterar el texto. */
class NarrationVerifierTest {

    private static final List<Fact> FACTS = List.of(
            new Fact("occupancy.0", "Ocupación: media", new BigDecimal("12.35"), "personas", null),
            new Fact("quality.0", "Calidad: completitud", new BigDecimal("0.93"), null, null),
            new Fact("period", "Periodo del reporte", null, null, "2026-11-01 a 2026-11-07"));

    @Test
    @DisplayName("Coma decimal, redondeo a la precisión escrita, proporción como porcentaje y fechas del periodo se verifican")
    void verifiesFiguresWrittenInOtherForms() {
        String text = "Del 2026-11-01 al 2026-11-07 la media fue 12,4 personas y la completitud, 93 %.";

        List<Narration.Figure> figures = FigureChecker.check(text, FACTS);

        assertThat(figures).allMatch(Narration.Figure::verified);
        assertThat(figures).extracting(Narration.Figure::factId).contains("occupancy.0", "quality.0");
        Narration.Figure mean = figures.stream().filter(f -> "occupancy.0".equals(f.factId())).findFirst().orElseThrow();
        assertThat(text.substring(mean.start(), mean.end())).isEqualTo("12,4");
    }

    @Test
    @DisplayName("Una cifra ausente de los hechos queda marcada como no verificada; un nombre como PM2.5 no es cifra")
    void marksFiguresAbsentFromTheFacts() {
        List<Narration.Figure> figures = FigureChecker.check("El PM2.5 subió y hubo 17 personas de media.", FACTS);

        assertThat(figures).singleElement().satisfies(f -> {
            assertThat(f.text()).isEqualTo("17");
            assertThat(f.verified()).isFalse();
            assertThat(f.factId()).isNull();
        });
    }
}
