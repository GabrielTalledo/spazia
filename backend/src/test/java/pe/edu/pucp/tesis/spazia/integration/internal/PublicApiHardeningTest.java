package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static pe.edu.pucp.tesis.spazia.integration.internal.PublicApiFlowTest.as;
import static pe.edu.pucp.tesis.spazia.integration.internal.PublicApiFlowTest.write;

import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.space.PublicSpaceQuery;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Regresiones de la API pública (SPEC-022 R3, R6; INV-05): rutas codificadas y métodos no declarados no saltan la clave ni el alcance,
 * la serie horaria incluye la hora en curso del {@code from}, autenticar no retiene dos conexiones a la vez y el uso se purga a los
 * 90 días (SPEC-022 §2.1 E).
 */
@SpringBootTest(properties = "spazia.integration.webhook.dispatcher.enabled=false")
@AutoConfigureMockMvc
class PublicApiHardeningTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    PublicSpaceQuery spaceQuery;

    @MockitoSpyBean
    AdminAccess access;

    @Autowired
    IntegrationMaintenance maintenance;

    private JsonNode client(String scopes, UUID... spaces) throws Exception {
        doReturn(true).when(access).totpRecent(any());
        UUID admin = PublicApiFlowTest.user(jdbc, "admin");
        StringBuilder ids = new StringBuilder();
        for (UUID s : spaces) {
            ids.append(ids.isEmpty() ? "" : ",").append('"').append(s).append('"');
        }
        String body = "{\"name\":\"Cliente %s\",\"scopes\":[%s],\"quota_per_minute\":600,\"space_ids\":[%s]}"
                .formatted(UUID.randomUUID(), scopes, ids);
        return JSON.readTree(mvc.perform(write(post("/api/v1/api-clients"), body).with(as(admin, "admin"))).andReturn()
                .getResponse().getContentAsString());
    }

    private MockHttpServletResponse call(HttpMethod method, String rawPath, String key) throws Exception {
        MockHttpServletRequestBuilder b = request(method, URI.create(rawPath));
        if (key != null) {
            b.header("X-Api-Key", key);
        }
        return mvc.perform(b).andReturn().getResponse();
    }

    @Test
    void encodedPathsAndUndeclaredMethodsNeverSkipKeyScopeOrSpace() throws Exception {
        UUID mine = PublicApiFlowTest.space(jdbc, "active");
        UUID other = PublicApiFlowTest.space(jdbc, "active");
        String key = client("\"space:read\"", mine).path("api_key").asString();
        for (String path : new String[] {"/api/%70ublic/v1/spaces/" + other, "/api/pub%6Cic/v1/spaces/" + other,
                "/api/pub%6cic/v1/spaces/" + other, "/%61pi/public/v1/spaces/" + other, "/api/%50ublic/v1/spaces/" + other,
                "/api/public/v1/%73paces/" + other, "/api/public;x/v1/spaces/" + other, "/api/public/v1/spaces;x=1/" + other,
                "/api/public/v1/spaces/" + other + "/", "/api/%70ublic/v1/spaces/" + other + "/current"}) {
            assertThat(call(HttpMethod.GET, path, null).getStatus()).as("sin clave " + path).isIn(400, 401, 404);
            MockHttpServletResponse keyed = call(HttpMethod.GET, path, key);
            assertThat(keyed.getStatus()).as("con clave " + path).isIn(400, 403, 404);
            assertThat(keyed.getContentAsString()).as(path).doesNotContain("Parque");
        }
        assertThat(call(HttpMethod.GET, "/api/%70ublic/v1/spaces/" + mine, null).getStatus()).isEqualTo(401);
        assertThat(call(HttpMethod.GET, "/api/%70ublic/v1/spaces/" + mine, key).getStatus()).isEqualTo(200);
        assertThat(call(HttpMethod.GET, "/api/public/v1/%73paces/" + other, key).getStatus()).isEqualTo(404);
        assertThat(call(HttpMethod.HEAD, "/api/public/v1/spaces/" + mine + "/current", key).getStatus()).isIn(403, 404);
        assertThat(call(HttpMethod.HEAD, "/api/public/v1/spaces/" + other, key).getStatus()).isEqualTo(404);
        assertThat(call(HttpMethod.HEAD, "/api/public/v1/spaces/" + mine, null).getStatus()).isEqualTo(401);
    }

    @Test
    void hourlySeriesKeepsTheHourThatContainsFrom() throws Exception {
        UUID space = PublicApiFlowTest.space(jdbc, "active");
        UUID zone = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active)
                        VALUES (?, ?, 'Zona', 1, '[]'::jsonb, true)""").param(zone).param(space).update();
        jdbc.sql("INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected) VALUES (?, ?, ?, 4, 6, 60, 60)")
                .param(space).param(zone).param(Timestamp.from(Instant.parse("2026-11-20T10:00:00Z"))).update();
        String key = client("\"space:read\",\"aggregates:read\"", space).path("api_key").asString();
        JsonNode points = JSON.readTree(call(HttpMethod.GET, "/api/public/v1/spaces/" + space
                + "/occupancy/series?from=2026-11-20T10:30:00Z&to=2026-11-20T12:00:00Z", key).getContentAsString()).path("points");
        assertThat(points).hasSize(2);
        assertThat(points.get(0).path("ts").asString()).isEqualTo("2026-11-20T10:00:00Z");
        assertThat(points.get(0).path("n").asInt()).isEqualTo(60);
    }

    @Test
    void authenticatingAndListingNeverHoldTwoConnections() throws Exception {
        UUID space = PublicApiFlowTest.space(jdbc, "active");
        String key = client("\"space:read\"", space).path("api_key").asString();
        AtomicInteger open = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        DataSource counting = new DelegatingDataSource(dataSource) {
            @Override
            public Connection getConnection() throws SQLException {
                Connection real = super.getConnection();
                peak.accumulateAndGet(open.incrementAndGet(), Math::max);
                return (Connection) java.lang.reflect.Proxy.newProxyInstance(Connection.class.getClassLoader(),
                        new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                            if ("close".equals(method.getName())) {
                                open.decrementAndGet();
                            }
                            return method.invoke(real, args);
                        });
            }
        };
        ApiClientStore store = new ApiClientStore(JdbcClient.create(counting), spaceQuery);
        assertThat(store.authenticate(key)).get().satisfies(c -> assertThat(c.spaceIds()).containsExactly(space));
        assertThat(store.list()).isNotEmpty();
        assertThat(peak.get()).isEqualTo(1);
    }

    @Test
    void usageOlderThanNinetyDaysIsPurged() throws Exception {
        UUID space = PublicApiFlowTest.space(jdbc, "active");
        UUID id = UUID.fromString(client("\"space:read\"", space).path("api_client_id").asString());
        Instant now = Instant.parse("2026-11-28T12:00:00Z");
        for (String hour : new String[] {"2026-08-29T11:00:00Z", "2026-08-31T12:00:00Z"}) {
            jdbc.sql("INSERT INTO api_client_usage_hour (api_client_id, space_id, hour, requests) VALUES (?, ?, ?, 1)")
                    .param(id).param(space).param(Timestamp.from(Instant.parse(hour))).update();
        }
        maintenance.purgeUsage(now);
        assertThat(jdbc.sql("SELECT hour FROM api_client_usage_hour WHERE api_client_id = ?").param(id)
                .query((rs, i) -> rs.getTimestamp(1).toInstant()).list())
                .containsExactly(Instant.parse("2026-08-31T12:00:00Z"));
    }
}
