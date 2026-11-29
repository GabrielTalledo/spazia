package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** DLT-028: 30 escrituras por minuto y persona en las rutas de flota (modos, despliegue, baja y rotación); la 31.ª responde 429. */
@SpringBootTest
@AutoConfigureMockMvc
class FleetWriteLimitTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("la escritura 31 de perfiles de modo en un minuto responde 429 con Retry-After")
    void modeWritesAreLimited() throws Exception {
        String token = adminSession();
        assertLimited(token, () -> put("/api/v1/node-mode-profiles/normal").contentType(MediaType.APPLICATION_JSON).content("{}"));
    }

    @Test
    @DisplayName("la escritura 31 de despliegues escalonados en un minuto responde 429 con Retry-After")
    void deploymentWritesAreLimited() throws Exception {
        String token = adminSession();
        assertLimited(token, () -> post("/api/v1/agent-deployments/" + UUID.randomUUID() + "/abort"));
    }

    @Test
    @DisplayName("baja, rotación y creación de despliegues comparten el cupo: tras 30 escrituras, las tres responden 429")
    void decommissionRotateAndCreateShareTheLimit() throws Exception {
        String token = adminSession();
        List<Supplier<MockHttpServletRequestBuilder>> routes = List.of(
                () -> post("/api/v1/nodes/" + UUID.randomUUID() + "/decommission").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"retiro\"}"),
                () -> post("/api/v1/nodes/" + UUID.randomUUID() + "/certificate/rotate"),
                () -> post("/api/v1/agent-deployments").contentType(MediaType.APPLICATION_JSON).content("{}"));
        for (int i = 0; i < 30; i++) {
            MockHttpServletResponse ok = send(token, routes.get(i % 3).get());
            assertThat(ok.getStatus()).as(ok.getContentAsString()).isNotIn(401, 403, 429);
        }
        for (Supplier<MockHttpServletRequestBuilder> route : routes) {
            MockHttpServletResponse limited = send(token, route.get());
            assertThat(limited.getStatus()).isEqualTo(429);
            assertThat(limited.getHeader("Retry-After")).isNotBlank();
        }
    }

    private void assertLimited(String token, Supplier<MockHttpServletRequestBuilder> request) throws Exception {
        for (int i = 0; i < 30; i++) {
            MockHttpServletResponse ok = send(token, request.get());
            assertThat(ok.getStatus()).as(ok.getContentAsString()).isNotIn(401, 403, 429);
        }
        MockHttpServletResponse limited = send(token, request.get());
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
        assertThat(limited.getContentType()).startsWith("application/problem+json");
    }

    private MockHttpServletResponse send(String token, MockHttpServletRequestBuilder request) throws Exception {
        request.cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t");
        return mvc.perform(request).andReturn().getResponse();
    }

    private String adminSession() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', true, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }
}
