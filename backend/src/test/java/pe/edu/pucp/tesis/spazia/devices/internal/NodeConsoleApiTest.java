package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SPEC-009 R1, R10–R12 e INV-05: serie agregada de latidos, filtro {@code kind}, campos nuevos de {@code Node} y {@code ETag}. */
@SpringBootTest
@AutoConfigureMockMvc
class NodeConsoleApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    JsonMapper json = JsonMapper.builder().build();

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

    private MockHttpServletResponse call(String token, String url, String ifNoneMatch) throws Exception {
        var b = get(url).cookie(new Cookie("__Host-session", token));
        if (ifNoneMatch != null) {
            b.header("If-None-Match", ifNoneMatch);
        }
        return mvc.perform(b).andReturn().getResponse();
    }

    private void heartbeat(UUID node, Instant ts, double temp, int queue) {
        jdbc.sql("""
                INSERT INTO node_heartbeat (node_id, ts, msg_id, uptime_s, cpu_pct, mem_pct, disk_pct, soc_temp_c, throttled, queue_depth,
                    link_type, agent_version, config_version)
                VALUES (:n, :ts, gen_random_uuid(), 10, 1, 1, 1, :t, false, :q, 'wifi', '1.0.0', 1)
                """).param("n", node).param("ts", java.time.OffsetDateTime.ofInstant(ts, java.time.ZoneOffset.UTC)).param("t", temp)
                .param("q", queue).update();
    }

    @Test
    @DisplayName("R10/R11: 30 días dan 120 cubetas de 6 h, el hueco sin latidos sale con mean nulo y n = 0, y un operador ajeno recibe 404")
    void thirtyDaySeriesHasGapsAndRespectsScope() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID spaceA = fx.space(1);
        UUID node = fx.node(spaceA);
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        // Latidos solo en las últimas 2 horas: casi todas las cubetas quedan vacías.
        heartbeat(node, now.minus(30, ChronoUnit.MINUTES), 50, 3);
        heartbeat(node, now.minus(20, ChronoUnit.MINUTES), 60, 5);
        String admin = session("admin");
        String url = "/api/v1/nodes/" + node + "/heartbeats/series?metric=soc_temp_c&from=" + now.minus(30, ChronoUnit.DAYS) + "&to=" + now;
        MockHttpServletResponse ok = call(admin, url, null);
        assertThat(ok.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(ok.getContentAsString());
        assertThat(body.path("bucket_s").asInt()).isEqualTo(21600);
        // 30 d / 6 h = 120 cubetas; el desalineo con el reloj puede sumar una más (≤ 500 siempre).
        assertThat(body.path("points").size()).isBetween(120, 121);
        long empty = body.path("points").valueStream().filter(p -> p.path("n").asInt() == 0).count();
        assertThat(empty).isGreaterThanOrEqualTo(118);
        body.path("points").forEach(p -> {
            if (p.path("n").asInt() == 0) {
                assertThat(p.path("mean").isNull()).isTrue();
            }
        });
        double max = body.path("points").valueStream().filter(p -> p.path("n").asInt() > 0).mapToDouble(p -> p.path("max").asDouble()).max()
                .orElseThrow();
        assertThat(max).isEqualTo(60.0);
        String foreign = session("operator", fx.space(1));
        assertThat(call(foreign, url, null).getStatus()).isEqualTo(404);
        assertThat(call(session("operator", spaceA), url, null).getStatus()).isEqualTo(200);
        // Rango invertido y métrica desconocida.
        assertThat(call(admin, "/api/v1/nodes/" + node + "/heartbeats/series?metric=soc_temp_c&from=" + now + "&to=" + now.minus(1, ChronoUnit.HOURS),
                null).getStatus()).isEqualTo(422);
        assertThat(call(admin, "/api/v1/nodes/" + node + "/heartbeats/series?metric=otra", null).getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("R1/R12/R22: Node trae display_name, queue_depth y quarantine_state; getNode y la serie responden 304 con su ETag; kind filtra eventos")
    void nodeViewEtagAndKindFilter() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID node = fx.node(fx.space(1));
        jdbc.sql("UPDATE node SET display_name = 'Nodo 7', quarantine_state = 'quarantined' WHERE node_id = ?").param(node).update();
        heartbeat(node, Instant.now().minus(5, ChronoUnit.MINUTES), 40, 9);
        for (String kind : new String[] {"node_started", "node_started", "sensor_fault"}) {
            jdbc.sql("""
                    INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, payload, sent_at, received_at)
                    VALUES (gen_random_uuid(), :n, gen_random_uuid(), 'event', :k, '{}'::jsonb, now(), now())
                    """).param("n", node).param("k", kind).update();
        }
        String admin = session("admin");
        MockHttpServletResponse first = call(admin, "/api/v1/nodes/" + node, null);
        JsonNode view = json.readTree(first.getContentAsString());
        assertThat(view.path("display_name").asString()).isEqualTo("Nodo 7");
        assertThat(view.path("queue_depth").asInt()).isEqualTo(9);
        assertThat(view.path("quarantine_state").asString()).isEqualTo("quarantined");
        String etag = first.getHeader("ETag");
        assertThat(etag).isNotBlank();
        assertThat(call(admin, "/api/v1/nodes/" + node, etag).getStatus()).isEqualTo(304);
        assertThat(call(admin, "/api/v1/nodes", null).getHeader("ETag")).isNotBlank();
        String series = "/api/v1/nodes/" + node + "/heartbeats/series?metric=queue_depth&from=" + Instant.now().minus(2, ChronoUnit.HOURS)
                .truncatedTo(ChronoUnit.HOURS) + "&to=" + Instant.now().truncatedTo(ChronoUnit.HOURS).plus(1, ChronoUnit.HOURS);
        String seriesTag = call(admin, series, null).getHeader("ETag");
        assertThat(call(admin, series, seriesTag).getStatus()).isEqualTo(304);
        JsonNode events = json.readTree(call(admin, "/api/v1/nodes/" + node + "/events?kind=node_started", null).getContentAsString());
        assertThat(events.path("items").size()).isEqualTo(2);
    }
}
