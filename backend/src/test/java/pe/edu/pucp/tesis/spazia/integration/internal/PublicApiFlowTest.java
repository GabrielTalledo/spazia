package pe.edu.pucp.tesis.spazia.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Flujo de la API pública contra la base (SPEC-022 §3 R1 a R9; CP-23): la clave se ve una vez y se guarda su hash, matriz de
 * autenticación y alcance, cuota con 429 y cabeceras, y respuestas agregadas sin datos personales ni de dispositivos.
 */
@SpringBootTest(properties = "spazia.integration.webhook.dispatcher.enabled=false")
@AutoConfigureMockMvc
class PublicApiFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    AdminAccess access;

    static UUID space(JdbcClient jdbc, String status) {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                        INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                        VALUES (?, 'Parque', ?, 'park', 40, CAST(? AS jsonb), '#112233', true, ?)""")
                .param(id).param(id.toString().replace("-", "").substring(0, 10))
                .param("{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day))
                .param(status).update();
        return id;
    }

    static UUID user(JdbcClient jdbc, String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                        VALUES (?, 'test', ?, ?, 'Persona', '#445566', ?, 'active')""")
                .param(id).param(id.toString()).param(id + "@example.test").param(role).update();
        return id;
    }

    static RequestPostProcessor as(UUID user, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder b, String body) {
        return b.header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : body);
    }

    private JsonNode createClient(UUID admin, String scopes, int quota, UUID... spaces) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (UUID s : spaces) {
            ids.append(ids.isEmpty() ? "" : ",").append('"').append(s).append('"');
        }
        String body = "{\"name\":\"Cliente %s\",\"scopes\":[%s],\"quota_per_minute\":%d,\"space_ids\":[%s]}"
                .formatted(UUID.randomUUID(), scopes, quota, ids);
        MockHttpServletResponse r = mvc.perform(write(post("/api/v1/api-clients"), body).with(as(admin, "admin")))
                .andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return JSON.readTree(r.getContentAsString());
    }

    private MockHttpServletResponse call(String path, String key) throws Exception {
        MockHttpServletRequestBuilder b = get(path);
        if (key != null) {
            b.header("X-Api-Key", key);
        }
        return mvc.perform(b).andReturn().getResponse();
    }

    @Test
    void keyIsShownOnceStoredHashedAndCreationNeedsAdminWithSecondFactor() throws Exception {
        doReturn(true).when(access).totpRecent(any());
        UUID admin = user(jdbc, "admin");
        UUID space = space(jdbc, "active");
        JsonNode created = createClient(admin, "\"space:read\"", 60, space);
        String key = created.path("api_key").asString();
        assertThat(key).startsWith(created.path("key_prefix").asString() + ".");
        byte[] hash = jdbc.sql("SELECT key_hash FROM api_client WHERE api_client_id = ?::uuid")
                .param(created.path("api_client_id").asString()).query(byte[].class).single();
        assertThat(hash).hasSize(32).isEqualTo(ApiKeys.hash(key));
        String listed = mvc.perform(get("/api/v1/api-clients").with(as(admin, "admin"))).andReturn().getResponse().getContentAsString();
        assertThat(listed).contains(created.path("key_prefix").asString()).doesNotContain(key).doesNotContain("api_key");

        UUID operator = user(jdbc, "operator");
        assertThat(mvc.perform(write(post("/api/v1/api-clients"), "{}").with(as(operator, "operator"))).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        doReturn(false).when(access).totpRecent(any());
        MockHttpServletResponse noTotp = mvc.perform(write(post("/api/v1/api-clients"), "{}").with(as(admin, "admin")))
                .andReturn().getResponse();
        assertThat(noTotp.getStatus()).isEqualTo(403);
        assertThat(noTotp.getContentAsString()).contains("totp_required");
    }

    @Test
    void authenticationMatrixScopeQuotaAndRevocation() throws Exception {
        doReturn(true).when(access).totpRecent(any());
        UUID admin = user(jdbc, "admin");
        UUID mine = space(jdbc, "active");
        UUID other = space(jdbc, "active");
        JsonNode created = createClient(admin, "\"space:read\"", 5, mine);
        String key = created.path("api_key").asString();

        assertThat(call("/api/public/v1/spaces", null).getStatus()).isEqualTo(401);
        assertThat(call("/api/public/v1/spaces", "spz_abcdefgh." + "A".repeat(43)).getStatus()).isEqualTo(401);
        assertThat(call("/api/public/v1/spaces?api_key=" + key, null).getStatus()).isEqualTo(400);
        MockHttpServletResponse ok = call("/api/public/v1/spaces/" + mine, key);
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(ok.getHeader("Cache-Control")).contains("no-store");
        assertThat(ok.getHeader("RateLimit-Limit")).isEqualTo("5");
        MockHttpServletResponse foreign = call("/api/public/v1/spaces/" + other, key);
        MockHttpServletResponse missing = call("/api/public/v1/spaces/" + UUID.randomUUID(), key);
        assertThat(foreign.getStatus()).isEqualTo(404);
        assertThat(JSON.readTree(foreign.getContentAsString()).path("title"))
                .isEqualTo(JSON.readTree(missing.getContentAsString()).path("title"));
        assertThat(call("/api/public/v1/spaces/" + mine + "/current", key).getStatus()).isEqualTo(403);
        assertThat(call("/api/public/v1/spaces", key).getStatus()).isEqualTo(200);
        MockHttpServletResponse limited = call("/api/public/v1/spaces", key);
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("RateLimit-Remaining")).isEqualTo("0");
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
        int throttled = jdbc.sql("SELECT coalesce(sum(throttled), 0)::int FROM api_client_usage_hour WHERE api_client_id = ?::uuid")
                .param(created.path("api_client_id").asString()).query(Integer.class).single();
        assertThat(throttled).isEqualTo(1);

        assertThat(mvc.perform(write(post("/api/v1/api-clients/" + created.path("api_client_id").asString() + "/revoke"), null)
                .with(as(admin, "admin"))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(call("/api/public/v1/spaces", key).getStatus()).isEqualTo(401);
    }

    @Test
    void aggregatesOnlyWithNullGapsAndNoPersonalOrDeviceFields() throws Exception {
        doReturn(true).when(access).totpRecent(any());
        UUID admin = user(jdbc, "admin");
        UUID space = space(jdbc, "active");
        String key = createClient(admin, "\"space:read\",\"aggregates:read\"", 60, space).path("api_key").asString();
        String base = "/api/public/v1/spaces/" + space;
        StringBuilder all = new StringBuilder();
        for (String path : List.of("", "/" + space, "/" + space + "/current", "/" + space + "/occupancy/series"
                + "?from=2026-11-01T00:00:00Z&to=2026-11-01T03:00:00Z", "/" + space + "/availability?date=2026-11-30",
                "/" + space + "/events?from=2026-11-01T00:00:00Z&to=2026-11-30T00:00:00Z")) {
            MockHttpServletResponse r = call("/api/public/v1/spaces" + path, key);
            assertThat(r.getStatus()).as(path + " " + r.getContentAsString()).isEqualTo(200);
            all.append(r.getContentAsString());
        }
        assertThat(all.toString()).doesNotContain("user_id", "email", "node_id", "msg_id", "app_user");
        JsonNode occupancy = JSON.readTree(call(base + "/occupancy/series?from=2026-11-01T00:00:00Z&to=2026-11-01T03:00:00Z",
                key).getContentAsString());
        assertThat(occupancy.path("points")).hasSize(3);
        assertThat(occupancy.path("points").get(0).path("mean").isNull()).isTrue();
        assertThat(occupancy.path("points").get(0).path("n").asInt()).isZero();
        assertThat(call(base + "/series?variable=no_existe&from=2026-11-01T00:00:00Z&to=2026-11-02T00:00:00Z", key).getStatus())
                .isEqualTo(400);
        assertThat(call(base + "/occupancy/series?from=2026-01-01T00:00:00Z&to=2026-11-01T00:00:00Z", key).getStatus())
                .isEqualTo(400);
        assertThat(call(base + "/current?raw=1", key).getStatus()).isEqualTo(400);
    }
}
