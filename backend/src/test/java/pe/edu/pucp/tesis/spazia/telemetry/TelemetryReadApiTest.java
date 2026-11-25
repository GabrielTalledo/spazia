package pe.edu.pucp.tesis.spazia.telemetry;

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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

/** R22 (ETag y 304), INV-05 y DLT-037 (403/404) en las rutas de lectura, y suma de zonas de la serie de ocupación sin {@code zone_id}. */
@SpringBootTest
@AutoConfigureMockMvc
class TelemetryReadApiTest {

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

    private MockHttpServletResponse call(String path, String token, String ifNoneMatch) throws Exception {
        var request = get(path).cookie(new Cookie("__Host-session", token));
        if (ifNoneMatch != null) {
            request.header("If-None-Match", ifNoneMatch);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    @Test
    @DisplayName("Un rango de más de 5 años responde 400 antes de construir la cuadrícula, en ambas series")
    void rangeOverFiveYearsIsRejected() throws Exception {
        UUID space = new IngestFixture(jdbc).space(1);
        String operator = session("operator", space);
        String range = "from=2000-01-01T00:00:00Z&to=2010-01-01T00:00:00Z";
        assertThat(call("/api/v1/spaces/" + space + "/series?variable=temperature&" + range, operator, null).getStatus()).isEqualTo(400);
        assertThat(call("/api/v1/spaces/" + space + "/occupancy/series?" + range, operator, null).getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("R22: la segunda petición con If-None-Match da 304; DLT-037: fuera de alcance 403 y no visible 404")
    void etagGivesNotModifiedAndScopeIsEnforced() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID mine = fx.space(1);
        UUID other = fx.space(1);
        String operator = session("operator", mine);
        String series = "/api/v1/spaces/" + mine + "/series?variable=temperature";
        String current = "/api/v1/spaces/" + mine + "/current";

        MockHttpServletResponse first = call(series, operator, null);
        assertThat(first.getStatus()).isEqualTo(200);
        String etag = first.getHeader("ETag");
        assertThat(etag).isNotBlank();
        MockHttpServletResponse second = call(series, operator, etag);
        assertThat(second.getStatus()).isEqualTo(304);
        assertThat(second.getContentAsString()).isEmpty();

        MockHttpServletResponse now = call(current, operator, null);
        assertThat(now.getStatus()).isEqualTo(200);
        assertThat(call(current, operator, now.getHeader("ETag")).getStatus()).isEqualTo(304);

        assertThat(call("/api/v1/spaces/" + other + "/current", operator, null).getStatus()).isEqualTo(403);
        assertThat(call("/api/v1/spaces/" + UUID.randomUUID() + "/series?variable=temperature", operator, null).getStatus())
                .isEqualTo(404);
    }

    @Test
    @DisplayName("RF-08: la serie de ocupación sin zone_id suma las zonas por instante")
    void occupancySeriesWithoutZoneSumsZones() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID zoneA = fx.zone(space);
        UUID zoneB = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'Otra', 1, '[]'::jsonb, true)")
                .param(zoneB).param(space).update();
        UUID node = fx.node(space);
        java.time.Instant ts = java.time.Instant.now().minusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        for (UUID zone : new UUID[] {zoneA, zoneB}) {
            jdbc.sql("""
                    INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id)
                    VALUES (?, ?, ?, 4, 'ok', 1, 1, ?, gen_random_uuid())
                    """).param(space).param(zone).param(java.time.OffsetDateTime.ofInstant(ts, java.time.ZoneOffset.UTC)).param(node)
                    .update();
        }
        String admin = session("admin");
        MockHttpServletResponse r = call("/api/v1/spaces/" + space + "/occupancy/series?from=" + ts.minusSeconds(60) + "&to="
                + ts.plusSeconds(120), admin, null);
        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getContentAsString()).contains("\"max\":8").contains("\"mean\":8.0");
    }
}
