package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** D-17, RF-13, INV-10: el correo HTML escapa el texto, enlaza a la plataforma, trae alternativa en texto y no filtra datos internos. */
class EmailTemplateTest {

    private static final String LINK = "https://app.example.test/notificaciones";

    @Test
    @DisplayName("D-17: el HTML cuenta y resume los avisos, enlaza el botón y la alternativa en texto repite el contenido")
    void rendersSummaryLinkAndPlainAlternative() throws Exception {
        List<String> payloads = List.of("{\"title\":\"Alerta de severidad alta\",\"severity\":\"high\",\"alert_id\":\"x\"}",
                "{\"title\":\"Alerta de severidad alta\"}", "{\"title\":\"Tu reporte está listo\"}");

        EmailTemplate.Rendered mail = EmailTemplate.render(payloads, LINK);

        assertThat(mail.subject()).isEqualTo("Spazia: tienes 3 avisos nuevos");
        assertThat(mail.html()).contains("lang=\"es\"", "max-width:600px", "Tienes 3 avisos nuevos", "Alerta de severidad alta",
                "Tu reporte está listo", "href=\"" + LINK + "\"", "Ver avisos").doesNotContain("<script", "<img", "alert_id");
        assertThat(mail.text()).contains("Tienes 3 avisos nuevos", "2 × Alerta de severidad alta", "Ver avisos: " + LINK, "aceptaste los avisos")
                .doesNotContain("<", "alert_id");
        Files.writeString(Path.of("target", "email-preview.html"), mail.html(), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("D-17: el texto del aviso y el enlace se escapan, y un esquema no web no llega al botón")
    void escapesTextAndRejectsUnsafeLink() {
        EmailTemplate.Rendered mail = EmailTemplate.render(List.of("{\"title\":\"<b onclick=\\\"x()\\\">Ojo</b> & más\"}", "no es json"),
                "javascript:alert(1)");

        assertThat(mail.html()).contains("&lt;b onclick=&quot;x()&quot;&gt;Ojo&lt;/b&gt; &amp; más", "Aviso nuevo", "href=\"#\"")
                .doesNotContain("<b onclick", "javascript:");
    }
}
