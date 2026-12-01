package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fachada SensorThings (SPEC-030 R13 a R15; FE-89, CP-41, INV-05): apagada no existe para ningún método, encendida es solo de
 * lectura con la clave, el alcance y los parámetros de la API pública, y sus observaciones repiten la serie horaria de la API.
 */
@SpringBootTest(properties = {"spazia.integration.webhook.dispatcher.enabled=false", "spazia.identity.switch-cache=0s"})
@AutoConfigureMockMvc
class SensorThingsFacadeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STA = "/sensorthings/v1.1";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    AdminAccess access;

    @AfterEach
    void switchOff() {
        facade(false);
    }

    @Test
    void offIsNotFoundForEveryMethodAndOnIsReadOnlyWithinTheKeyScope() throws Exception {
        UUID mine = PublicApiFlowTest.space(jdbc, "active");
        UUID hidden = PublicApiFlowTest.space(jdbc, "active");
        jdbc.sql("UPDATE space SET public_data_enabled = false WHERE space_id = ?").param(hidden).update();
        UUID foreign = PublicApiFlowTest.space(jdbc, "active");
        String key = key(mine, hidden);

        facade(false);
        assertThat(call(HttpMethod.GET, STA + "/Things", key).getStatus()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, STA + "/Things", key).getStatus()).isEqualTo(404);

        facade(true);
        MockHttpServletResponse write = call(HttpMethod.POST, STA + "/Things", key);
        assertThat(write.getStatus()).isEqualTo(405);
        assertThat(write.getHeader("Allow")).isEqualTo("GET");
        assertThat(call(HttpMethod.DELETE, STA + "/Things('" + mine + "')", key).getStatus()).isEqualTo(405);
        assertThat(call(HttpMethod.GET, STA + "/Things", null).getStatus()).isEqualTo(401);

        MockHttpServletResponse things = call(HttpMethod.GET, STA + "/Things?$count=true", key);
        assertThat(things.getStatus()).isEqualTo(200);
        assertThat(things.getHeader("Cache-Control")).contains("no-store");
        assertThat(things.getHeader("RateLimit-Limit")).isEqualTo("60");
        JsonNode body = JSON.readTree(things.getContentAsString());
        assertThat(body.path("@iot.count").asInt()).isEqualTo(1);
        assertThat(body.path("value").get(0).path("@iot.id").asString()).isEqualTo(mine.toString());
        assertThat(call(HttpMethod.GET, STA + "/Things('" + foreign + "')", key).getStatus()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, STA + "/Things('" + hidden + "')", key).getStatus()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, STA + "/Datastreams('" + foreign + "~occupancy')/Observations", key).getStatus())
                .isEqualTo(404);

        MockHttpServletResponse unsupported = call(HttpMethod.GET, STA + "/Things?$search=x", key);
        assertThat(unsupported.getStatus()).isEqualTo(400);
        assertThat(JSON.readTree(unsupported.getContentAsString()).path("title").asString())
                .isEqualTo("Esta consulta no está disponible en la fachada");
        assertThat(call(HttpMethod.GET, STA + "/Things?$expand=Things/Locations", key).getStatus()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, STA + "/Things?$filter=phenomenonTime%20ge%202026-11-20T00:00:00Z", key).getStatus())
                .isEqualTo(400);
        assertThat(call(HttpMethod.GET, STA + "/Things?$orderby=phenomenonTime%20desc", key).getStatus()).isEqualTo(400);
        assertThat(body.path("value").get(0).path("@iot.selfLink").asString()).matches("^https?://[^/]+/sensorthings/v1\\.1/Things\\('.+'\\)$");
    }

    @Test
    void observationsRepeatTheHourlySeriesOfThePublicApi() throws Exception {
        UUID space = PublicApiFlowTest.space(jdbc, "active");
        jdbc.sql("INSERT INTO space_variable (space_id, variable_id, enabled) VALUES (?, 1, true)").param(space).update();
        jdbc.sql("INSERT INTO reading_hour (space_id, variable_id, hour, sum, min, max, mean, n) VALUES (?, 1, ?, 1290, 20.5, 23, 21.5, 60)")
                .param(space).param(Timestamp.from(Instant.parse("2026-11-20T10:00:00Z"))).update();
        jdbc.sql("INSERT INTO reading_hour (space_id, variable_id, hour, sum, min, max, mean, n) VALUES (?, 1, ?, 880, 21, 23, 22, 40)")
                .param(space).param(Timestamp.from(Instant.parse("2026-11-20T13:00:00Z"))).update();
        UUID zone = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active)
                        VALUES (?, ?, 'Zona', 1, '[]'::jsonb, true)""").param(zone).param(space).update();
        jdbc.sql("INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected) VALUES (?, ?, ?, 4, 6, 60, 60)")
                .param(space).param(zone).param(Timestamp.from(Instant.parse("2026-11-20T11:00:00Z"))).update();
        String key = key(space);
        facade(true);

        String filter = "?$filter=phenomenonTime%20ge%202026-11-20T00:00:00Z%20and%20phenomenonTime%20le%202026-11-20T23:00:00Z";
        String range = "from=2026-11-20T00:00:00Z&to=2026-11-21T00:00:00Z&step=hour";
        JsonNode obs = JSON.readTree(call(HttpMethod.GET, STA + "/Datastreams('" + space + "~temperature')/Observations" + filter, key)
                .getContentAsString()).path("value");
        JsonNode series = JSON.readTree(call(HttpMethod.GET, "/api/public/v1/spaces/" + space + "/series?variable=temperature&" + range,
                key).getContentAsString()).path("points");
        assertThat(obs).hasSize(24).hasSameSizeAs(series);
        for (int i = 0; i < series.size(); i++) {
            JsonNode o = obs.get(i);
            JsonNode p = series.get(i);
            assertThat(o.path("phenomenonTime").asString()).startsWith(p.path("ts").asString() + "/");
            assertThat(o.path("result")).isEqualTo(p.path("mean"));
            assertThat(o.path("parameters").path("min")).isEqualTo(p.path("min"));
            assertThat(o.path("parameters").path("max")).isEqualTo(p.path("max"));
            assertThat(o.path("parameters").path("n")).isEqualTo(p.path("n"));
        }
        assertThat(obs.get(10).path("result").asDouble()).isEqualTo(21.5);
        assertThat(obs.get(11).path("result").isNull()).isTrue();
        assertThat(obs.get(11).path("parameters").path("n").asInt()).isZero();

        JsonNode occ = JSON.readTree(call(HttpMethod.GET, STA + "/Datastreams('" + space + "~occupancy')/Observations" + filter, key)
                .getContentAsString()).path("value");
        JsonNode occSeries = JSON.readTree(call(HttpMethod.GET, "/api/public/v1/spaces/" + space + "/occupancy/series?" + range, key)
                .getContentAsString()).path("points");
        for (int i = 0; i < occSeries.size(); i++) {
            assertThat(occ.get(i).path("result")).isEqualTo(occSeries.get(i).path("mean"));
            assertThat(occ.get(i).path("parameters").path("max")).isEqualTo(occSeries.get(i).path("max"));
            assertThat(occ.get(i).path("parameters").path("n")).isEqualTo(occSeries.get(i).path("n"));
        }

        JsonNode page = JSON.readTree(call(HttpMethod.GET, STA + "/Datastreams('" + space + "~temperature')/Observations" + filter
                + "&$top=2&$skip=10", key).getContentAsString());
        assertThat(page.path("value")).hasSize(2);
        assertThat(page.path("@iot.nextLink").asString()).contains("$skip=12").contains("$top=2");
        String id = page.path("value").get(0).path("@iot.id").asString();
        JsonNode one = JSON.readTree(call(HttpMethod.GET, STA + "/Observations('" + id + "')?$expand=Datastream", key)
                .getContentAsString());
        assertThat(one.path("result").asDouble()).isEqualTo(21.5);
        assertThat(one.path("Datastream").path("@iot.id").asString()).isEqualTo(space + "~temperature");
    }

    @Test
    void staListsOpaqueNodeThingsWithTheStandardFormat() throws Exception {
        UUID space = PublicApiFlowTest.space(jdbc, "active");
        UUID other = PublicApiFlowTest.space(jdbc, "active");
        for (UUID s : List.of(space, other)) {
            jdbc.sql("INSERT INTO space_variable (space_id, variable_id, enabled) VALUES (?, 1, true)").param(s).update();
        }
        UUID first = node(space);
        UUID second = node(other);
        String key = key(space, other);
        String base = "/api/sta/v1.1";

        facade(false);
        assertThat(call(HttpMethod.GET, base + "/Things", key).getStatus()).isEqualTo(404);
        facade(true);
        assertThat(call(HttpMethod.POST, base + "/Things", key).getStatus()).isEqualTo(405);
        assertThat(call(HttpMethod.GET, base + "/Things", null).getStatus()).isEqualTo(401);
        MockHttpServletResponse root = call(HttpMethod.GET, base, key);
        assertThat(root.getStatus()).as(root.getContentAsString()).isEqualTo(200);
        assertThat(JSON.readTree(root.getContentAsString()).path("value").get(0).path("url").asString()).endsWith(base + "/Things");

        MockHttpServletResponse things = call(HttpMethod.GET, base + "/Things?$top=1&$expand=Locations", key);
        assertThat(things.getStatus()).as(things.getContentAsString()).isEqualTo(200);
        assertThat(things.getContentAsString()).doesNotContain(first.toString()).doesNotContain(second.toString())
                .doesNotContain("_space");
        JsonNode page = JSON.readTree(things.getContentAsString());
        JsonNode thing = page.path("value").get(0);
        String id = thing.path("@iot.id").asString();
        assertThat(id).matches("n-[0-9a-f]{24}");
        assertThat(thing.path("name").asString()).isEqualTo("Nodo 1");
        assertThat(thing.path("@iot.selfLink").asString()).endsWith(base + "/Things('" + id + "')");
        assertThat(thing.path("Locations").get(0).path("@iot.id").asString()).isIn(space.toString(), other.toString());
        assertThat(page.path("@iot.nextLink").asString()).contains(base + "/Things").contains("$skip=1");

        JsonNode streams = JSON.readTree(call(HttpMethod.GET, base + "/Things('" + id + "')/Datastreams", key).getContentAsString())
                .path("value");
        assertThat(streams.get(0).path("Thing@iot.navigationLink").asString()).endsWith(base + "/Things('" + id + "')");
        assertThat(call(HttpMethod.GET, base + "/Things('" + first + "')", key).getStatus()).isEqualTo(404);
    }

    private UUID node(UUID space) {
        UUID node = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version)
                VALUES (:id, :id::text, 'rpi5', false, true, 'active', '1.0.0', 1)""").param("id", node).update();
        jdbc.sql("""
                INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid)
                VALUES (gen_random_uuid(), :n, :s, tstzrange(now() - interval '1 day', NULL))""")
                .param("n", node).param("s", space).update();
        return node;
    }

    private String key(UUID... spaces) throws Exception {
        doReturn(true).when(access).totpRecent(any());
        UUID admin = PublicApiFlowTest.user(jdbc, "admin");
        StringBuilder ids = new StringBuilder();
        for (UUID s : spaces) {
            ids.append(ids.isEmpty() ? "" : ",").append('"').append(s).append('"');
        }
        String body = "{\"name\":\"Cliente %s\",\"scopes\":[\"space:read\",\"aggregates:read\"],\"quota_per_minute\":60,\"space_ids\":[%s]}"
                .formatted(UUID.randomUUID(), ids);
        MockHttpServletResponse r = mvc.perform(PublicApiFlowTest.write(post("/api/v1/api-clients"), body)
                .with(PublicApiFlowTest.as(admin, "admin"))).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return JSON.readTree(r.getContentAsString()).path("api_key").asString();
    }

    private void facade(boolean on) {
        jdbc.sql("UPDATE feature_switch SET enabled = ? WHERE switch_key = 'sensorthings_facade'").param(on).update();
    }

    private MockHttpServletResponse call(HttpMethod method, String path, String key) throws Exception {
        var b = method == HttpMethod.GET ? get(URI.create(path)) : request(method, URI.create(path));
        if (key != null) {
            b.header("X-Api-Key", key);
        }
        return mvc.perform(b).andReturn().getResponse();
    }
}
