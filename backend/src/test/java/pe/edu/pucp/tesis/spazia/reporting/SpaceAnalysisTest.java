package pe.edu.pucp.tesis.spazia.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** CAMBIO-022: resúmenes diarios, episodios con huecos, UV sin la noche, ocupación en la condición y umbrales por espacio. */
@SpringBootTest
@AutoConfigureMockMvc
class SpaceAnalysisTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private final JsonMapper json = JsonMapper.builder().build();
    private final LocalDate day = LocalDate.now(LIMA).minusDays(1);

    @Test
    @DisplayName("racha con hueco de 4 minutos, saltos, dosis UV sin la noche, ocupación y solo variables habilitadas")
    void computesDaysAndEpisodes() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1, 3);
        jdbc.sql("UPDATE space SET opening_hours = ?::jsonb WHERE space_id = ?").param(everyDay()).param(space).update();
        UUID node = fx.node(space);
        UUID zone = fx.zone(space);
        // La humedad queda deshabilitada: sus lecturas no deben aparecer ni formar el índice de calor.
        jdbc.sql("INSERT INTO space_variable (space_id, variable_id, enabled) VALUES (?, 2, false)").param(space).update();
        // 33 °C de 10:00 a 10:09 y de 10:14 a 10:19, 30 °C a las 10:20 y 34 °C de 10:21 a 10:25.
        readings(space, node, 1, 10, 0, 9, 33);
        readings(space, node, 1, 10, 14, 19, 33);
        readings(space, node, 1, 10, 20, 20, 30);
        readings(space, node, 1, 10, 21, 25, 34);
        readings(space, node, 2, 10, 0, 9, 80);
        readings(space, node, 3, 3, 0, 9, 0);
        readings(space, node, 3, 12, 0, 9, 7);
        for (int m = 0; m < 5; m++) {
            jdbc.sql("""
                            INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id)
                            VALUES (?, ?, ?, 4, 'ok', 1, 1, ?, ?)""")
                    .param(space).param(zone).param(day.atTime(10, m).atZone(LIMA).toInstant().atOffset(ZoneOffset.UTC))
                    .param(node).param(UUID.randomUUID()).update();
        }
        String token = session("operator", space);

        JsonNode body = ok(call("/api/v1/spaces/" + space + "/analysis?from=" + day + "&to=" + day, token));
        assertThat(body.get("variables").valueStream().map(v -> v.get("code").asString()))
                .containsExactly("uv_index", "temperature", "occupancy");
        assertThat(body.get("calendar").get(0).get("open_hours").size()).isEqualTo(10);
        JsonNode temperature = find(body.get("days"), "variable", "temperature");
        assertThat(temperature.get("minutes_above").asInt()).isEqualTo(21);
        assertThat(temperature.get("longest_run_minutes").asInt()).isEqualTo(16);
        assertThat(temperature.get("jumps").asInt()).isEqualTo(2);
        assertThat(temperature.get("expected_minutes").asInt()).isEqualTo(600);
        assertThat(temperature.get("max").asDouble()).isEqualTo(34.0);
        assertThat(temperature.get("dose_sed").isNull()).isTrue();
        JsonNode uv = find(body.get("days"), "variable", "uv_index");
        assertThat(uv.get("minutes").asInt()).isEqualTo(10);
        assertThat(uv.get("min").asDouble()).isEqualTo(7.0);
        assertThat(uv.get("expected_minutes").asInt()).isEqualTo(720);
        assertThat(uv.get("dose_sed").asDouble()).isEqualTo(1.05);
        assertThat(uv.get("categories").get(0).get("level").asString()).isEqualTo("high");
        JsonNode first = find(body.get("episodes"), "kind", "temperature");
        assertThat(first.get("minutes").asInt()).isEqualTo(16);
        assertThat(first.get("starts_at").asString()).isEqualTo(day.atTime(10, 0).atZone(LIMA).toInstant().toString());
        assertThat(first.get("ends_at").asString()).isEqualTo(day.atTime(10, 20).atZone(LIMA).toInstant().toString());
        assertThat(first.get("people_max").asInt()).isEqualTo(4);
        JsonNode occupied = find(body.get("occupancy_conditions"), "kind", "temperature");
        assertThat(occupied.get("occupied_minutes").asInt()).isEqualTo(5);
        assertThat(occupied.get("high_minutes").asInt()).isEqualTo(5);
        assertThat(occupied.get("people_mean").asDouble()).isEqualTo(4.0);

        assertThat(call("/api/v1/spaces/" + space + "/analysis?from=" + day.minusDays(31) + "&to=" + day, token).getStatus())
                .isEqualTo(422);
        assertThat(call("/api/v1/spaces/" + space + "/analysis?from=ayer", token).getStatus()).isEqualTo(400);
        assertThat(call("/api/v1/spaces/" + space + "/analysis", session("user")).getStatus()).isEqualTo(403);
        JsonNode defaults = ok(call("/api/v1/spaces/" + space + "/analysis", token));
        assertThat(defaults.get("calendar").size()).isEqualTo(7);
    }

    @Test
    @DisplayName("umbrales: referencia, personalizado, regla activa «por encima», regreso a la referencia y validación")
    void thresholds() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        readings(space, node, 1, 10, 0, 9, 33);
        readings(space, node, 1, 10, 10, 14, 35);
        String token = session("operator", space);
        String path = "/api/v1/spaces/" + space + "/analysis-thresholds";
        String analysis = "/api/v1/spaces/" + space + "/analysis?from=" + day + "&to=" + day;

        JsonNode items = ok(call(path, token)).get("items");
        assertThat(items.size()).isEqualTo(7);
        assertThat(items.valueStream().map(i -> i.get("source").asString())).containsOnly("reference");
        var probe = save(path, token, "{\"items\":[{\"key\":\"temperature\",\"source\":\"alert_rule\"}]}");
        assertThat(probe.getStatus()).as(probe.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(422);
        assertThat(save(path, token, "{\"items\":[{\"key\":\"temperature\",\"source\":\"custom\",\"value\":200}]}").getStatus())
                .isEqualTo(422);
        assertThat(save(path, token, "{\"items\":[]}").getStatus()).isEqualTo(400);

        JsonNode custom = find(ok(save(path, token, "{\"items\":[{\"key\":\"temperature\",\"source\":\"custom\",\"value\":34}]}"))
                .get("items"), "key", "temperature");
        assertThat(custom.get("value").asDouble()).isEqualTo(34.0);
        assertThat(custom.get("reference_value").asDouble()).isEqualTo(32.0);
        assertThat(find(ok(call(analysis, token)).get("episodes"), "kind", "temperature").get("minutes").asInt()).isEqualTo(5);

        UUID rule = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO alert_rule (alert_rule_id, space_id, source, variable_id, operator, threshold_high, hold_seconds,
                            hysteresis, severity, enabled) VALUES (?, ?, 'variable', 1, 'above', 33.5, 60, 0.5, 'medium', true)""")
                .param(rule).param(space).update();
        JsonNode fromRule = find(ok(save(path, token, "{\"items\":[{\"key\":\"temperature\",\"source\":\"alert_rule\"}]}"))
                .get("items"), "key", "temperature");
        assertThat(fromRule.get("source").asString()).isEqualTo("alert_rule");
        assertThat(fromRule.get("value").asDouble()).isEqualTo(33.5);

        jdbc.sql("UPDATE alert_rule SET enabled = false WHERE alert_rule_id = ?").param(rule).update();
        JsonNode back = find(ok(call(path, token)).get("items"), "key", "temperature");
        assertThat(back.get("source").asString()).isEqualTo("reference");
        assertThat(back.get("alert_rule_value").isNull()).isTrue();
        ok(save(path, token, "{\"items\":[{\"key\":\"temperature\",\"source\":\"reference\"}]}"));
        assertThat(jdbc.sql("SELECT count(*) FROM analysis_threshold WHERE space_id = ?").param(space).query(Long.class).single())
                .isZero();
        assertThat(call(path, session("user")).getStatus()).isEqualTo(403);
    }

    private static String everyDay() {
        String interval = "[[\"08:00\",\"18:00\"]]";
        StringBuilder out = new StringBuilder("{");
        for (String d : new String[] {"mon", "tue", "wed", "thu", "fri", "sat", "sun"}) {
            out.append(out.length() > 1 ? "," : "").append('"').append(d).append("\":").append(interval);
        }
        return out.append('}').toString();
    }

    private void readings(UUID space, UUID node, int variable, int hour, int from, int to, double value) {
        for (int m = from; m <= to; m++) {
            jdbc.sql("INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) "
                            + "VALUES (?, ?, ?, ?, ?, ?, 4, ?, ?)")
                    .param(space).param((short) variable)
                    .param(day.atTime(hour, m).atZone(LIMA).toInstant().atOffset(ZoneOffset.UTC))
                    .param(value).param(value).param(value).param(node).param(UUID.randomUUID()).update();
        }
    }

    private static JsonNode find(JsonNode array, String field, String value) {
        return array.valueStream().filter(n -> n.get(field).asString().equals(value)).findFirst().orElseThrow();
    }

    private JsonNode ok(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).isEqualTo(200);
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private MockHttpServletResponse call(String path, String token) throws Exception {
        return mvc.perform(get(path).cookie(new Cookie("__Host-session", token))).andReturn().getResponse();
    }

    private MockHttpServletResponse save(String path, String token, String body) throws Exception {
        return mvc.perform(put(path).cookie(new Cookie("__Host-session", token)).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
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
