package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** R28 / FE-101 / OC-02: latidos y eventos del nodo se paginan con cursor {@code (ts, id)} sin saltos ni repeticiones. */
@SpringBootTest
@AutoConfigureMockMvc
class NodeListsApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    JsonMapper json = JsonMapper.builder().build();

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

    private JsonNode page(String token, String url) throws Exception {
        var response = mvc.perform(get(url).cookie(new Cookie("__Host-session", token))).andReturn().getResponse();
        assertThat(response.getStatus()).as(url).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    private List<JsonNode> walk(String token, String base) throws Exception {
        List<JsonNode> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonNode p = page(token, base + "?limit=2" + (cursor == null ? "" : "&cursor=" + cursor));
            p.path("items").forEach(seen::add);
            cursor = p.path("next_cursor").isNull() ? null : p.path("next_cursor").asString();
            pages++;
        } while (cursor != null && pages < 10);
        assertThat(cursor).as("el recorrido termina").isNull();
        return seen;
    }

    @Test
    @DisplayName("OC-02: 5 latidos y 5 eventos, dos de ellos en el mismo instante, se recorren de a 2 sin saltos ni repeticiones")
    void cursorWalksAllRows() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID node = fx.node(fx.space(1));
        for (int i = 0; i < 5; i++) {
            // Los eventos 3 y 4 comparten instante: el desempate por identificador evita saltos y repeticiones.
            int eventMinutes = Math.min(i, 3);
            jdbc.sql("""
                    INSERT INTO node_heartbeat (node_id, ts, msg_id, uptime_s, cpu_pct, mem_pct, disk_pct, soc_temp_c, throttled,
                        queue_depth, link_type, agent_version, config_version)
                    VALUES (:n, date_trunc('second', now()) - make_interval(mins => :m), gen_random_uuid(), 10, 1, 1, 1, 40, false, 0,
                        'wifi', '1.0.0', 1)
                    """).param("n", node).param("m", i + 1).update();
            jdbc.sql("""
                    INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, payload, sent_at, received_at)
                    VALUES (gen_random_uuid(), :n, gen_random_uuid(), 'event', 'node_started', jsonb_build_object('n', :i),
                        now() - interval '1 hour', date_trunc('second', now()) - make_interval(mins => :m))
                    """).param("n", node).param("i", i).param("m", eventMinutes + 1).update();
        }
        String token = adminToken();
        List<JsonNode> heartbeats = walk(token, "/api/v1/nodes/" + node + "/heartbeats");
        assertThat(heartbeats).hasSize(5);
        assertThat(heartbeats.stream().map(h -> h.path("ts").asString()).distinct()).hasSize(5);
        List<JsonNode> events = walk(token, "/api/v1/nodes/" + node + "/events");
        assertThat(events).hasSize(5);
        assertThat(events.stream().map(e -> e.path("detail").path("n").asInt()).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(0, 1, 2, 3, 4);
    }
}
