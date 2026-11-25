package pe.edu.pucp.tesis.spazia.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** INV-05 y DLT-037: la cookie de sesión se resuelve por sha256 y el alcance sale de la base (404 no visible, 403 fuera de alcance). */
@SpringBootTest
@AutoConfigureMockMvc
class SpaceAccessTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private String session(String role, UUID... assigned) throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', :role, 'active')
                """).param("u", user).param("email", user + "@example.org").param("role", role).update();
        for (UUID space : assigned) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(user).param(space).update();
        }
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }

    private int status(UUID space, String token) throws Exception {
        var request = get("/api/v1/spaces/" + space + "/variables");
        if (token != null) {
            request.cookie(new Cookie("__Host-session", token));
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("INV-05: sin sesión o con cookie desconocida 401; operador asignado 200, no asignado 403; borrador 404; admin global")
    void scopeFollowsSessionAndAssignment() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID mine = fx.space(1);
        UUID other = fx.space(1);
        UUID draft = fx.space(1);
        jdbc.sql("UPDATE space SET status = 'draft' WHERE space_id = ?").param(draft).update();
        String operator = session("operator", mine, draft);

        assertThat(status(mine, null)).isEqualTo(401);
        assertThat(status(mine, "desconocida")).isEqualTo(401);
        assertThat(status(mine, operator)).isEqualTo(200);
        assertThat(status(other, operator)).isEqualTo(403);
        assertThat(status(draft, operator)).isEqualTo(404);
        assertThat(status(UUID.randomUUID(), operator)).isEqualTo(404);
        String admin = session("admin");
        assertThat(status(other, admin)).isEqualTo(200);
    }
}
