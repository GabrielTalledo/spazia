package pe.edu.pucp.tesis.spazia.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.reporting.api.Anomalies;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SPEC-028 R2, R3 y R7: reintento sin duplicados, retención de 400 días, API igual al puerto, 200 sin serie externa si la fuente falla y 403 de usuario. */
@SpringBootTest
@AutoConfigureMockMvc
class AnalysisApiTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final AtomicReference<String> SOURCE_BODY = new AtomicReference<>("no es json");
    private static HttpServer server;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    List<ScheduledTaskHandler> handlers;

    @Autowired
    Anomalies anomalies;

    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource
    static void source(DynamicPropertyRegistry registry) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/uvi", exchange -> {
            byte[] body = SOURCE_BODY.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        registry.add("spazia.uvi.url",
                () -> "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + "/uvi");
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @Test
    @DisplayName("la tarea diaria guarda un episodio una sola vez y la API coincide con reporting.api.Anomalies")
    void scanIsIdempotentAndMatchesPort() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(2);
        UUID node = fx.node(space);
        LocalDate yesterday = LocalDate.now(LIMA).minusDays(1);
        for (int i = 0; i < 2; i++) {
            jdbc.sql("INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) "
                            + "VALUES (?, 2, ?, 140, 140, 140, 4, ?, ?)")
                    .param(space).param(yesterday.atTime(10, i).atZone(LIMA).toInstant().atOffset(ZoneOffset.UTC)).param(node)
                    .param(UUID.randomUUID()).update();
        }
        jdbc.sql("INSERT INTO anomaly (anomaly_id, space_id, variable_code, rule, started_at, ended_at, minutes, observed, threshold) "
                        + "VALUES (?, ?, 'relative_humidity', 'impossible_value', now() - interval '401 days', "
                        + "now() - interval '401 days', 1, 140, 100)")
                .param(UUID.randomUUID()).param(space).update();
        assertThat(jdbc.sql("SELECT cron_expr FROM scheduled_task WHERE scope = 'global' AND kind = 'anomaly_scan'")
                .query(String.class).list()).containsExactly("0 2 * * *");
        ScheduledTaskHandler scan = handlers.stream().filter(h -> h.type() == TaskType.ANOMALY_SCAN).findFirst().orElseThrow();
        var context = new ScheduledTaskHandler.TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(),
                LocalDate.now(LIMA).atTime(2, 0).atZone(LIMA).toInstant(), 1, LIMA, Map.of());
        scan.run(context);
        scan.run(context);

        assertThat(jdbc.sql("SELECT count(*) FROM anomaly WHERE space_id = ?").param(space).query(Long.class).single()).isEqualTo(1L);
        MockHttpServletResponse response = call("/api/v1/spaces/" + space + "/anomalies?variable=relative_humidity",
                session("operator", space));
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        var port = anomalies.find(space, "relative_humidity", null, null, 50);
        assertThat(body.get("total").asInt()).isEqualTo(port.total()).isEqualTo(1);
        JsonNode item = body.get("items").get(0);
        assertThat(item.get("rule").asString()).isEqualTo("impossible_value").isEqualTo(port.items().getFirst().rule().code());
        assertThat(item.get("reference").asDouble()).isEqualTo(100.0).isEqualTo(port.items().getFirst().reference());
        assertThat(item.get("minutes").asInt()).isEqualTo(2);
        assertThat(item.get("explanation").asString()).isNotBlank();
        MockHttpServletResponse every = call("/api/v1/spaces/" + space + "/anomalies", session("operator", space));
        assertThat(every.getStatus()).isEqualTo(200);
        assertThat(json.readTree(every.getContentAsString(StandardCharsets.UTF_8)).get("total").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("con la fuente fallando la respuesta es 200 sin serie externa; al responder aparece; usuario 403")
    void uviSourceDownIsOmitted() throws Exception {
        UUID space = new IngestFixture(jdbc).space(3);
        jdbc.sql("UPDATE space SET boundary_geojson = ?::jsonb WHERE space_id = ?")
                .param("{\"type\":\"Polygon\",\"coordinates\":[[[-77.0,-12.0],[-76.999,-12.0],[-76.999,-11.999],[-77.0,-12.0]]]}")
                .param(space).update();
        String path = "/api/v1/spaces/" + space + "/uvi-comparison";
        String token = session("operator", space);

        SOURCE_BODY.set("no es json");
        MockHttpServletResponse down = call(path, token);
        assertThat(down.getStatus()).isEqualTo(200);
        JsonNode body = json.readTree(down.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("official_available").asBoolean()).isFalse();
        assertThat(body.get("source").isNull()).isTrue();
        assertThat(body.get("hours").size()).isZero();

        SOURCE_BODY.set("{\"hourly\":{\"time\":[\"%sT12:00\"],\"uv_index\":[7.4]}}".formatted(LocalDate.now(LIMA)));
        body = json.readTree(call(path, token).getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("official_available").asBoolean()).isTrue();
        assertThat(body.get("hours").get(0).get("forecast").asDouble()).isEqualTo(7.4);

        assertThat(call(path, session("user")).getStatus()).isEqualTo(403);
    }

    private MockHttpServletResponse call(String path, String token) throws Exception {
        return mvc.perform(get(path).cookie(new Cookie("__Host-session", token))).andReturn().getResponse();
    }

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
        jdbc.sql("""
                INSERT INTO user_session (token_hash, app_user_id, idle_expires_at, absolute_expires_at, mfa_verified, ip_trunc, user_agent)
                VALUES (:h, :u, now() + interval '1 hour', now() + interval '8 hours', false, '10.0.0.0', 'prueba')
                """).param("h", MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)))
                .param("u", user).update();
        return token;
    }
}
