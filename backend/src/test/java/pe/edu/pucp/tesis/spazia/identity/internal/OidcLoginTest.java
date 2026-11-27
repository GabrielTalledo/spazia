package pe.edu.pucp.tesis.spazia.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * CP-28 local: ingreso con un proveedor OIDC doble (el intercambio devuelve las afirmaciones ya validadas; la validación de firma
 * y nonce de {@code OidcProvider} no se ejerce aquí) y segundo factor del administrador (SPEC-003 R6 a R11).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(OidcLoginTest.Double.class)
class OidcLoginTest {

    private static volatile IdentityProvider.Claims next;

    @TestConfiguration
    static class Double {
        @Bean
        @Primary
        IdentityProvider doubleProvider() {
            return new IdentityProvider() {
                @Override
                public URI authorizationUri(String state, String nonce, String codeChallenge) {
                    return URI.create("http://idp.invalid/authorize?state=" + state + "&nonce=" + nonce);
                }

                @Override
                public Claims exchange(String code, String codeVerifier, String expectedNonce) {
                    return next;
                }
            };
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TotpService totp;
    @Autowired
    JsonMapper mapper;

    /** Recorre login y callback; devuelve {estado HTTP, ubicación, cookie de sesión o vacío}. */
    private String[] login(String email, boolean verified, String hd) throws Exception {
        next = new IdentityProvider.Claims("https://idp.invalid", "s-" + UUID.randomUUID(), email, verified, hd, "Persona de prueba");
        var start = mvc.perform(get("/auth/login")).andReturn().getResponse();
        String state = UriComponentsBuilder.fromUriString(start.getHeader("Location")).build().getQueryParams().getFirst("state");
        String oidc = cookie(start.getHeaders("Set-Cookie"), "__Host-oidc");
        var done = mvc.perform(get("/auth/callback").param("code", "c").param("state", state).param("scope", "email").param("authuser", "0")
                .cookie(new Cookie("__Host-oidc", oidc))).andReturn().getResponse();
        return new String[] {String.valueOf(done.getStatus()), done.getHeader("Location"), cookie(done.getHeaders("Set-Cookie"), "__Host-session")};
    }

    private static String cookie(List<String> headers, String name) {
        return headers.stream().filter(h -> h.startsWith(name + "=")).map(h -> h.substring(name.length() + 1).split(";")[0]).findFirst().orElse("");
    }

    private MockHttpServletRequestBuilder withSession(MockHttpServletRequestBuilder b, String token) {
        return b.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON);
    }

    private UUID seedAdmin(String email) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'urn:spazia:preassigned', :email, :email, 'Administrador de prueba', '#112233', 'admin', 'active')
                """).param("id", id).param("email", email).update();
        jdbc.sql("INSERT INTO allowed_domain (domain, created_by) VALUES ('gmail.com', ?), ('pucp.edu.pe', ?) ON CONFLICT DO NOTHING")
                .param(id).param(id).update();
        return id;
    }

    @Test
    @DisplayName("CP-28: state ajeno 403; correo no verificado 403; dominio fuera de lista rechazado; gmail.com permitido entra como user")
    void oidcCases() throws Exception {
        seedAdmin("admin-" + UUID.randomUUID() + "@gmail.com");
        assertThat(mvc.perform(get("/auth/callback").param("code", "c").param("state", "ajeno")).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(login("a" + UUID.randomUUID() + "@gmail.com", false, null)[0]).isEqualTo("403");
        assertThat(login("c" + UUID.randomUUID() + "@ejemplo.org", true, "ejemplo.org")[1]).isEqualTo("/login?error=not_allowed");
        String[] ok = login("d" + UUID.randomUUID() + "@gmail.com", true, null);
        assertThat(ok[1]).isEqualTo("/");
        var me = mvc.perform(withSession(get("/api/v1/me"), ok[2])).andReturn().getResponse();
        assertThat(me.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(me.getContentAsString()).path("role").asString()).isEqualTo("user");
        assertThat(mvc.perform(get("/api/v1/me")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("D-09: el admin sin TOTP no hace acciones sensibles; confirma el factor, recibe códigos, y tras 5 fallos queda bloqueado")
    void totpGateAndLockout() throws Exception {
        String email = "admin-" + UUID.randomUUID() + "@gmail.com";
        UUID id = seedAdmin(email);
        String[] in = login(email, true, null);
        assertThat(in[1]).isEqualTo("/login?step=totp");
        String body = "{\"email\":\"x" + UUID.randomUUID() + "@gmail.com\"}";
        var denied = mvc.perform(withSession(post("/api/v1/allowed-emails"), in[2]).content(body)).andReturn().getResponse();
        assertThat(denied.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(denied.getContentAsString()).path("code").asString()).isEqualTo("totp_required");

        assertThat(mvc.perform(withSession(post("/api/v1/auth/totp-enrollment"), in[2])).andReturn().getResponse().getStatus()).isEqualTo(201);
        String right = TotpService.code(totp.secretOf(id), Instant.now().getEpochSecond() / 30);
        var verified = mvc.perform(withSession(post("/api/v1/auth/sessions/totp"), in[2]).content("{\"code\":\"" + right + "\"}")).andReturn().getResponse();
        assertThat(verified.getStatus()).isEqualTo(200);
        var recovery = mapper.readTree(verified.getContentAsString()).path("recovery_codes");
        assertThat(recovery.size()).isEqualTo(10);
        // Dos códigos erróneos que no coinciden con ningún código de recuperación ni con un TOTP vigente (pasos -1 a +2).
        java.util.Set<String> taken = new java.util.HashSet<>();
        recovery.forEach(n -> taken.add(n.asString()));
        long nowStep = Instant.now().getEpochSecond() / 30;
        for (long st = nowStep - 1; st <= nowStep + 2; st++) {
            taken.add(TotpService.code(totp.secretOf(id), st));
        }
        java.util.List<String> wrong = new java.util.ArrayList<>();
        for (int n = 1; wrong.size() < 2; n++) {
            String candidate = String.format("%06d", n);
            if (!taken.contains(candidate)) {
                wrong.add(candidate);
            }
        }
        String rotated = cookie(verified.getHeaders("Set-Cookie"), "__Host-session");
        assertThat(rotated).isNotEqualTo(in[2]);
        assertThat(mvc.perform(withSession(post("/api/v1/allowed-emails"), rotated).content(body)).andReturn().getResponse().getStatus()).isEqualTo(201);
        assertThat(mvc.perform(withSession(post("/api/v1/allowed-emails"), rotated).content(body)).andReturn().getResponse().getStatus()).isEqualTo(409);

        for (int i = 0; i < 5; i++) {
            assertThat(mvc.perform(withSession(post("/api/v1/auth/sessions/totp"), rotated).content("{\"code\":\"" + wrong.get(i % 2) + "\"}"))
                    .andReturn().getResponse().getStatus()).isEqualTo(i < 4 ? 403 : 429);
        }
        String after = TotpService.code(totp.secretOf(id), Instant.now().getEpochSecond() / 30 + 1);
        assertThat(mvc.perform(withSession(post("/api/v1/auth/sessions/totp"), rotated).content("{\"code\":\"" + after + "\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(429);
    }
}
