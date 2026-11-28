package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture.Person;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.ValidationResultReceived;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-69 (SPEC-024 R11 y R12, ADR-0024 P3, INV-02): campaña con 3 sesiones y 2 conteos manuales da cobertura 2/3; 409 sin zonas
 * publicadas o con una campaña abierta; 422 por zona desconocida; una parte repetida no suma dos veces.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ValidationCampaignIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;
    @Autowired
    DeviceGateway gateway;
    @Autowired
    ValidationParts parts;

    UUID space;
    UUID node;
    Person admin;

    @BeforeEach
    void setUp() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        space = fx.space(1);
        node = fx.node(space);
        jdbc.sql("UPDATE node SET link_state = 'online' WHERE node_id = ?").param(node).update();
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"vision\":{\"enabled\":true}}}}");
        admin = SessionFixture.create(jdbc, "admin");
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String body) throws Exception {
        return mvc.perform(req.cookie(new Cookie("__Host-session", admin.token())).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private String campaign() {
        String start = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        String session = "{\"starts_at\":\"" + start + "\",\"duration_s\":600}";
        return "{\"node_id\":\"" + node + "\",\"name\":\"Tarde\",\"sessions\":[" + session + "," + session + "," + session + "]}";
    }

    private ValidationResultReceived part(UUID session, int part, int parts, int count) {
        String sample = "{\"at\":\"2026-11-28T15:00:00Z\",\"counts\":{\"cancha\":" + count + "},\"quality\":\"ok\",\"confidence\":0.8}";
        String payload = "{\"session_id\":\"" + session + "\",\"zones_version\":1,\"part\":" + part + ",\"parts\":" + parts
                + ",\"samples\":[" + sample + "]}";
        return new ValidationResultReceived(UUID.randomUUID(), node, session, payload, Instant.now());
    }

    @Test
    @DisplayName("409 sin zonas y con campaña abierta; parte repetida sin doble suma; 422 por zona desconocida; cobertura 2/3")
    void campaignLifecycle() throws Exception {
        String base = "/api/v1/spaces/" + space + "/validation-campaigns";
        var noZones = send(post(base), campaign());
        assertThat(noZones.getStatus()).isEqualTo(409);
        assertThat(noZones.getContentAsString()).contains("zones_not_published");
        new IngestFixture(jdbc).zone(space);
        jdbc.sql("UPDATE zone SET name = 'cancha' WHERE space_id = ?").param(space).update();
        var created = send(post(base), campaign());
        assertThat(created.getStatus()).isEqualTo(201);
        assertThat(send(post(base), campaign()).getStatus()).isEqualTo(409);
        JsonNode c = json.readTree(created.getContentAsString());
        String campaignId = c.get("campaign_id").asString();
        List<UUID> sessions = c.get("sessions").valueStream().map(s -> UUID.fromString(s.get("session_id").asString())).toList();
        jdbc.sql("UPDATE validation_session SET state = 'sent' WHERE campaign_id = ?::uuid").param(campaignId).update();

        // Otra versión de zonas deja la sesión fallida y auditada como acción del sistema; luego se restablece.
        assertThat(parts.accept(new ValidationResultReceived(UUID.randomUUID(), node, sessions.get(0),
                "{\"session_id\":\"" + sessions.get(0) + "\",\"zones_version\":2,\"part\":1,\"parts\":1,\"samples\":[{}]}",
                Instant.now()))).isEqualTo(ValidationParts.Outcome.FAILED);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'occupancy.validation.session_failed' "
                + "AND entity_id = ? AND actor_kind = 'system'").param(sessions.get(0)).query(Integer.class).single()).isEqualTo(1);
        jdbc.sql("UPDATE validation_session SET state = 'sent' WHERE session_id = ?").param(sessions.get(0)).update();

        assertThat(parts.accept(part(sessions.get(0), 1, 2, 4))).isEqualTo(ValidationParts.Outcome.PARTIAL);
        assertThat(parts.accept(part(sessions.get(0), 1, 2, 4))).isEqualTo(ValidationParts.Outcome.DUPLICATE);
        assertThat(parts.accept(part(sessions.get(0), 2, 2, 6))).isEqualTo(ValidationParts.Outcome.CAPTURED);
        assertThat(parts.accept(part(sessions.get(1), 1, 1, 3))).isEqualTo(ValidationParts.Outcome.CAPTURED);
        assertThat(parts.accept(part(sessions.get(2), 1, 1, 5))).isEqualTo(ValidationParts.Outcome.CAPTURED);
        assertThat(jdbc.sql("SELECT auto_counts -> 'cancha' ->> 'mean' FROM validation_session WHERE session_id = ?")
                .param(sessions.get(0)).query(String.class).single()).isEqualTo("5.0");

        String manual = base + "/" + campaignId + "/sessions/";
        assertThat(send(put(manual + sessions.get(0) + "/manual-count"), "{\"counts\":{\"grada\":2}}").getStatus()).isEqualTo(422);
        assertThat(send(put(manual + sessions.get(0) + "/manual-count"), "{\"counts\":{\"cancha\":6}}").getStatus()).isEqualTo(200);
        assertThat(send(put(manual + sessions.get(1) + "/manual-count"), "{\"counts\":{\"cancha\":3}}").getStatus()).isEqualTo(200);
        JsonNode result = json.readTree(send(get(base + "/" + campaignId), "").getContentAsString());
        assertThat(result.get("sessions_with_manual").asInt()).isEqualTo(2);
        assertThat(result.get("coverage").asDouble()).isCloseTo(2.0 / 3, org.assertj.core.data.Offset.offset(0.001));
    }
}
