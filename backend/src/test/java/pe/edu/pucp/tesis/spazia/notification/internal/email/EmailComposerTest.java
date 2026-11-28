package pe.edu.pucp.tesis.spazia.notification.internal.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plantilla única de correo: cabeceras por tipo, pie y equivalencia entre HTML y texto (SPEC-021 R13, R17). */
class EmailComposerTest {

    private static final Pattern UUID_LIKE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Locale ES = Locale.of("es", "PE");

    private final ClasspathEmailComposer composer = new ClasspathEmailComposer("https://example.test");

    private static Map<String, Object> model() {
        return Map.of("title", "Parte del sábado", "rows", List.of(List.of("Reservas", "12"), List.of("Ocupación pico", "35 %")),
                "paragraphs", List.of("Día tranquilo & sin alertas."), "path", "/reports");
    }

    @Test
    @DisplayName("R13: el parte diario lleva baja en un clic; la confirmación de reserva no; ambos con preferencias y texto plano")
    void headersByKind() {
        var daily = composer.compose(EmailKind.DAILY_OPS, "daily_ops", ES, model(), Optional.of("tok"));
        var booking = composer.compose(EmailKind.RESERVATION, "reservation_confirmed", ES, model(), Optional.empty());

        assertThat(daily.headers()).containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click")
                .hasEntrySatisfying("List-Unsubscribe", v -> assertThat(v).contains("/api/v1/email-unsubscribe?token=tok"));
        assertThat(booking.headers()).doesNotContainKeys("List-Unsubscribe", "List-Unsubscribe-Post");
        for (var mail : List.of(daily, booking)) {
            assertThat(mail.text()).contains("https://example.test/profile").isNotBlank();
            assertThat(mail.html()).contains("https://example.test/profile");
        }
    }

    @Test
    @DisplayName("R17: sin identificadores internos, datos escapados y el texto plano con los mismos datos que el HTML")
    void plainTextMatchesHtml() {
        var mail = composer.compose(EmailKind.DAILY_OPS, "daily_ops", ES, model(), Optional.of("tok"));

        assertThat(UUID_LIKE.matcher(mail.html()).find()).isFalse();
        assertThat(UUID_LIKE.matcher(mail.text()).find()).isFalse();
        assertThat(mail.html()).contains("color-scheme").contains("Día tranquilo &amp; sin alertas.");
        for (String datum : List.of("Parte del sábado", "Reservas", "12", "Ocupación pico", "35 %", "Día tranquilo & sin alertas.")) {
            assertThat(mail.text()).contains(datum);
        }
    }
}
