package pe.edu.pucp.tesis.spazia.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Personas y sesiones de prueba para las rutas de F3-06: crea la cuenta, su asignación y la cookie opaca (sha256 en la base). */
public final class SessionFixture {

    /** Persona creada y el valor de su cookie {@code __Host-session}. */
    public record Person(UUID id, String token) {
    }

    private SessionFixture() {
    }

    public static Person create(JdbcClient jdbc, String role, UUID... assigned) throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona de prueba', '#112233', :role, 'active')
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
        return new Person(user, token);
    }
}
