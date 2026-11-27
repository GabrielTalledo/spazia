package pe.edu.pucp.tesis.spazia.recommendation.internal.texts;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** FE-109: las variables desconocidas se rechazan antes de guardar y las conocidas se sustituyen; sin valor se muestra «—». */
class TextTemplateTest {

    @Test
    @DisplayName("FE-109: valida variables y sustituye {iuv} y {temperatura}; una lectura ausente no se muestra como cero")
    void validatesAndRendersVariables() {
        assertThat(TextTemplate.unknownVariables("UV {iuv} y {viento} a {temperatura} °C")).containsExactly("viento");
        assertThat(TextTemplate.unknownVariables("Hidrátate con {temperatura} °C")).isEmpty();
        Map<String, Double> values = new HashMap<>();
        values.put("iuv", 8.4);
        assertThat(TextTemplate.render("UV {iuv}; {temperatura} °C", values)).isEqualTo("UV 8; — °C");
    }
}
