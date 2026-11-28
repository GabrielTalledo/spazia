package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import pe.edu.pucp.tesis.spazia.notification.internal.email.ClasspathEmailComposer;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.notification.internal.email.HmacUnsubscribeTokens;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;
import tools.jackson.databind.json.JsonMapper;

/** Baja en un clic en la nube: clave persistente, kid inventado, token estable entre reintentos e IP del visitante (ADR-0020, R14, R18). */
class UnsubscribeHardeningTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final UnsubscribeTokens fixed = new HmacUnsubscribeTokens("k1",
            kid -> "k1".equals(kid) ? Optional.of("clave-de-prueba".getBytes(StandardCharsets.UTF_8)) : Optional.empty(), json);

    @Test
    @DisplayName("ADR-0020: con proveedor real y sin prefijo de SSM el arranque falla; un kid no admitido da 404 sin consultar SSM")
    void cloudKeysAreNeverEphemeralAndUnknownKidIsControlled() {
        EmailConfig config = new EmailConfig();
        assertThatThrownBy(() -> config.unsubscribeTokens("resend", "", "k1", "", "us-east-1", json))
                .isInstanceOf(IllegalStateException.class);

        UnsubscribeTokens cloud = config.unsubscribeTokens("resend", "/tesis-spazia-test/email/unsubscribe-hmac", "k1", "k0", "us-east-1",
                json);
        String forged = fixed.issue(UUID.randomUUID(), EmailKind.DAILY_OPS, Instant.now()).replaceFirst("^v1[.]k1", "v1.otra");
        assertThatThrownBy(() -> cloud.verify(forged, Instant.now())).isInstanceOf(UnsubscribeTokens.UnknownKey.class);
    }

    @Test
    @DisplayName("R18: el mismo lote da el mismo token y el mismo mensaje en cada reintento, aunque cambie el reloj")
    void tokenIsStableAcrossRetries() {
        EmailEnvelopes envelopes = new EmailEnvelopes(new ClasspathEmailComposer("https://example.test"), fixed, json,
                "https://example.test");
        UUID person = UUID.randomUUID();
        Instant created = Instant.parse("2031-03-01T11:00:00Z");
        var due = new NotificationStore.Due(UUID.randomUUID(), person, "sending", 1, created, null, "{\"title\":\"Parte\"}",
                EmailKind.DAILY_OPS, "daily_ops", "daily:2031-03-01");

        var first = envelopes.envelope("persona@example.test", person, List.of(due), created.plusSeconds(30));
        var retry = envelopes.envelope("persona@example.test", person, List.of(due), created.plusSeconds(600));

        assertThat(retry.idempotencyKey()).isEqualTo(first.idempotencyKey());
        assertThat(retry.headers()).isEqualTo(first.headers()).containsKey("List-Unsubscribe");
        assertThat(retry.text()).isEqualTo(first.text());
    }

    @Test
    @DisplayName("R14: la IP del visitante sale de CloudFront-Viewer-Address solo con confianza explícita, sin el puerto")
    void viewerAddressOnlyWhenTrusted() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader(ViewerAddress.HEADER, "198.51.100.10:46532");

        assertThat(ViewerAddress.of(request, true)).isEqualTo("198.51.100.10");
        assertThat(ViewerAddress.of(request, false)).isEqualTo("10.0.0.5");
    }
}
