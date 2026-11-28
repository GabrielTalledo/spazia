package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.notification.internal.email.ClasspathEmailComposer;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.notification.internal.email.HmacUnsubscribeTokens;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;
import tools.jackson.databind.json.JsonMapper;

/** Reglas puras de SPEC-021: variables de plantilla, plantilla única de correo, recordatorio y token de baja. */
class EmailRulesTest {

    private static final Instant NOW = Instant.parse("2031-03-10T15:00:00Z");

    @Test
    @DisplayName("Variables: conjunto cerrado y todas con valor")
    void templateVariables() {
        assertThat(TemplateVariables.render("Cierre de {{space_name}}: {{reason}}", Map.of("space_name", "Losa", "reason", "riego $1")))
                .isEqualTo("Cierre de Losa: riego $1");
        assertThatThrownBy(() -> TemplateVariables.used("{{otra}}")).isInstanceOf(TemplateVariables.Invalid.class)
                .hasMessage("unknown_variable");
        assertThatThrownBy(() -> TemplateVariables.render("{{date}}", Map.of())).hasMessage("missing_variable");
    }

    @Test
    @DisplayName("Correo: HTML y texto, escape, y baja en un clic solo en los tipos opcionales (DPR-032)")
    void composerAddsUnsubscribeOnlyToOptionalKinds() {
        ClasspathEmailComposer composer = new ClasspathEmailComposer("https://example.test");
        Map<String, Object> model = Map.of("title", "<b>Aviso</b>", "paragraphs", List.of("Texto"), "path", "/notices");
        var notice = composer.compose(EmailKind.NOTICE, "notice_published", java.util.Locale.of("es", "PE"), model, Optional.of("tok"));
        assertThat(notice.html()).contains("&lt;b&gt;Aviso").doesNotContain("<b>Aviso").contains("prefers-color-scheme");
        assertThat(notice.text()).contains("https://example.test/email/unsubscribe?token=tok");
        assertThat(notice.headers()).containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        var booking = composer.compose(EmailKind.RESERVATION, "reservation_confirmed", java.util.Locale.of("es", "PE"), model,
                Optional.of("tok"));
        assertThat(booking.headers()).isEmpty();
        assertThat(booking.text()).doesNotContain("unsubscribe");
    }

    @Test
    @DisplayName("Recordatorio: 24 h o 2 h antes, nunca en horas de silencio (DLT-044)")
    void reminderPlan() {
        LocalTime from = LocalTime.of(22, 0);
        LocalTime to = LocalTime.of(7, 0);
        Instant early = ReminderRules.plan(NOW, NOW.plusSeconds(72 * 3600), from, to).dueAt();
        assertThat(early).isEqualTo(NOW.plusSeconds(48 * 3600));
        assertThat(ReminderRules.plan(NOW, NOW.plusSeconds(10 * 3600), from, to).dueAt()).isEqualTo(NOW.plusSeconds(8 * 3600));
        assertThat(ReminderRules.plan(NOW, NOW.plusSeconds(3600), from, to).state()).isEqualTo("skipped_late");
        // Reserva a las 08:00 de Lima hecha la víspera: el aviso de las 06:00 caería en silencio y se adelanta a las 21:59.
        var quiet = ReminderRules.plan(NOW, Instant.parse("2031-03-11T13:00:00Z"), from, to);
        assertThat(quiet.state()).isEqualTo("scheduled");
        assertThat(quiet.dueAt()).isEqualTo(Instant.parse("2031-03-11T02:59:00Z"));
    }

    @Test
    @DisplayName("Token de baja: firma, caducidad a los 60 días y kid desconocido")
    void unsubscribeToken() {
        byte[] key = "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var tokens = new HmacUnsubscribeTokens("k1", kid -> "k1".equals(kid) ? Optional.of(key) : Optional.empty(),
                JsonMapper.builder().build());
        UUID user = UUID.randomUUID();
        String token = tokens.issue(user, EmailKind.REMINDER, NOW);
        assertThat(tokens.verify(token, NOW).userId()).isEqualTo(user);
        assertThatThrownBy(() -> tokens.verify(token, NOW.plusSeconds(61L * 86400))).isInstanceOf(UnsubscribeTokens.InvalidToken.class);
        assertThatThrownBy(() -> tokens.verify(token + "x", NOW)).isInstanceOf(UnsubscribeTokens.InvalidToken.class);
        assertThatThrownBy(() -> tokens.verify(token.replaceFirst("v1[.]k1", "v1.k9"), NOW))
                .isInstanceOf(UnsubscribeTokens.UnknownKey.class);
    }
}
