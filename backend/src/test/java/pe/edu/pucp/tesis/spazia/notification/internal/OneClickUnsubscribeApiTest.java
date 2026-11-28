package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;

/** Baja en un clic sin sesión ni cookies (SPEC-021 R14, DLT-045, RFC 8058) y purga del rastro a 180 días. */
@SpringBootTest
@AutoConfigureMockMvc
class OneClickUnsubscribeApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    UnsubscribeTokens tokens;

    @Autowired
    EmailPreferences preferences;

    private int oneClick(String token) throws Exception {
        return mvc.perform(post("/api/v1/email-unsubscribe").queryParam("token", token)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("List-Unsubscribe=One-Click"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("R14: dos POST con un token válido dan 204 y desactivan el tipo; GET no cambia nada; firma alterada 401; "
            + "kid desconocido 404; tipo sin baja 403")
    void oneClickTwice() throws Exception {
        UUID person = new NotificationFixture(jdbc).person("operator");
        String token = tokens.issue(person, EmailKind.DAILY_OPS, Instant.now());

        assertThat(mvc.perform(get("/api/v1/email-unsubscribe").queryParam("token", token)).andReturn().getResponse().getStatus())
                .isEqualTo(200);
        assertThat(preferences.enabled(person, EmailKind.DAILY_OPS)).isTrue();
        assertThat(oneClick(token)).isEqualTo(204);
        assertThat(oneClick(token)).isEqualTo(204);
        assertThat(preferences.enabled(person, EmailKind.DAILY_OPS)).isFalse();

        assertThat(oneClick(token.substring(0, token.length() - 2) + "xx")).isEqualTo(401);
        assertThat(oneClick(token.replaceFirst("^(v1)[.][^.]+", "$1.otra"))).isEqualTo(404);
        assertThat(oneClick(tokens.issue(person, EmailKind.RESERVATION, Instant.now()))).isEqualTo(403);
    }

    @Test
    @DisplayName("R14: sin token, GET y POST dan 401 antes de validar la petición; con token mal formado, 400")
    void missingTokenIsUnauthorizedAndMalformedIsBadRequest() throws Exception {
        for (var request : List.of(get("/api/v1/email-unsubscribe"), post("/api/v1/email-unsubscribe"),
                get("/api/v1/email-unsubscribe?x=1"), post("/api/v1/email-unsubscribe?token="))) {
            var response = mvc.perform(request).andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentType()).startsWith("application/problem+json");
            assertThat(response.getContentAsString()).contains("\"code\":\"invalid_signature\"");
        }
        assertThat(mvc.perform(get("/api/v1/email-unsubscribe?token=abc")).andReturn().getResponse().getStatus())
                .isEqualTo(400);
        assertThat(oneClick("abc")).isEqualTo(400);
    }

    @Test
    @DisplayName("R14: por encima de 10 por minuto desde una IP responde 429 con Retry-After; la cabecera del visitante no se cree "
            + "sin confianza explícita en el origen")
    void rateLimitedWithRetryAfter() throws Exception {
        MockHttpServletResponse last = null;
        for (int i = 0; i < 11; i++) {
            String viewer = "203.0.113." + i + ":5000";
            last = mvc.perform(get("/api/v1/email-unsubscribe").queryParam("token", "abc")
                    .header("CloudFront-Viewer-Address", viewer).with(r -> {
                        r.setRemoteAddr("10.77.0.1");
                        return r;
                    })).andReturn().getResponse();
        }
        assertThat(last.getStatus()).isEqualTo(429);
        assertThat(Integer.parseInt(last.getHeader("Retry-After"))).isBetween(1, 60);
        assertThat(last.getContentType()).startsWith("application/problem+json");
    }

    @Test
    @DisplayName("R14: con cookie de sesión la baja no queda fuera del CSRF: sin Origin ni token anti-CSRF responde 403")
    void csrfExemptionOnlyWithoutSession() throws Exception {
        var response = mvc.perform(post("/api/v1/email-unsubscribe").queryParam("token", "abc")
                .cookie(new Cookie("__Host-session", "cualquiera"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("List-Unsubscribe=One-Click")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("ADR-0020: la purga borra el rastro de bajas de más de 180 días y conserva la preferencia")
    void purgeTokenUses() {
        UUID person = new NotificationFixture(jdbc).person("user");
        Instant now = Instant.now();
        String old = "a".repeat(63) + "1";
        jdbc.sql("DELETE FROM email_unsubscribe_token_use WHERE token_hash = ?").param(old).update();
        preferences.recordUse(old, person, EmailKind.NOTICE, "local", now.minus(EmailPreferences.TOKEN_USE_RETENTION).minusSeconds(60));
        preferences.set(person, EmailKind.NOTICE, false, "one_click", now);

        preferences.purgeTokenUses(now);

        assertThat(preferences.tokenUsed(old)).isFalse();
        assertThat(preferences.enabled(person, EmailKind.NOTICE)).isFalse();
    }
}
