package pe.edu.pucp.tesis.spazia.telemetry.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/**
 * RNF-09 / OC-02 (MEDIDO, local, datos sintéticos, DLT-022): 100 espacios con un año de agregados diarios de temperatura; se pide la serie
 * de un año de cada espacio con la caché vacía y el p95 de la respuesta completa (autorización, consulta, LTTB y JSON) no pasa de 300 ms.
 * Los valores salen de una fórmula determinista (sin azar), de modo que cada corrida lee los mismos datos.
 */
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=3")
@AutoConfigureMockMvc
class SeriesPerformanceTest {

    private static final int SPACES = 100;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private String adminToken() throws Exception {
        UUID user = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:u, 'test', :u::text, :email, 'Persona', '#112233', 'admin', 'active')
                """).param("u", user).param("email", user + "@example.org").update();
        String token = UUID.randomUUID().toString();
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", hash).param("u", user).update();
        return token;
    }

    @Test
    @DisplayName("RNF-09/OC-02: p95 de /series de un año en 100 espacios ≤ 300 ms (MEDIDO, local, datos sintéticos)")
    void yearSeriesP95() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        List<UUID> spaces = new ArrayList<>();
        for (int i = 0; i < SPACES + 3; i++) {
            UUID space = fx.space(1);
            spaces.add(space);
            jdbc.sql("""
                    INSERT INTO reading_day (space_id, variable_id, day, sum, min, max, mean, n)
                    SELECT :s, 1, d::date, mean * 1440, mean - 3, mean + 3, mean, 1440
                    FROM (SELECT d, (22 + 6 * sin(extract(doy FROM d) / 58.0 + :k))::real AS mean
                          FROM generate_series(current_date - 400, current_date, interval '1 day') AS d) x
                    """).param("s", space).param("k", (double) i).update();
        }
        String token = adminToken();
        Instant to = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        Instant from = to.minus(365, ChronoUnit.DAYS);
        for (int i = 0; i < 3; i++) {
            request(spaces.get(SPACES + i), from, to, token);
        }
        List<Long> millis = new ArrayList<>();
        for (int i = 0; i < SPACES; i++) {
            long t0 = System.nanoTime();
            String body = request(spaces.get(i), from, to, token);
            millis.add((System.nanoTime() - t0) / 1_000_000L);
            assertThat(body).contains("\"points\"");
        }
        millis.sort(Long::compare);
        long p95 = millis.get((int) Math.ceil(0.95 * millis.size()) - 1);
        System.out.println("RNF-09 local: /series 1 año, 100 espacios, p95 = " + p95 + " ms, máx = " + millis.get(millis.size() - 1) + " ms");
        assertThat(p95).isLessThanOrEqualTo(300L);
    }

    private String request(UUID space, Instant from, Instant to, String token) throws Exception {
        var res = mvc.perform(get("/api/v1/spaces/" + space + "/series").param("variable", "temperature")
                .param("from", from.toString()).param("to", to.toString()).cookie(new Cookie("__Host-session", token))).andReturn()
                .getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        return res.getContentAsString();
    }
}
