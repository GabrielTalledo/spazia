package pe.edu.pucp.tesis.spazia.devices.internal.zones;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** ADR-0024 P1: publicar zonas las lleva al Shadow {@code zones} y luego anuncia la versión en {@code config}. */
@SpringBootTest
@AutoConfigureMockMvc
class ZoneShadowIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    DeviceGateway gateway;
    @Autowired
    ZonesShadow zones;

    @Test
    @DisplayName("La versión publicada llega al nodo con polígonos planos y vision.zones_version")
    void publishedZonesReachNode() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        jdbc.sql("UPDATE node SET link_state = 'online' WHERE node_id = ?").param(node).update();
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"version\":1,"
                + "\"vision\":{\"enabled\":true,\"every_s\":60,\"model\":\"people@1.3.0\"}}}}");
        var admin = SessionFixture.create(jdbc, "admin", space);

        var res = mvc.perform(post("/api/v1/spaces/" + space + "/zones").cookie(new Cookie("__Host-session", admin.token()))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content("{\"image_width_px\":320,\"node_id\":\"" + node + "\",\"zones\":[{\"name\":\"cancha\","
                        + "\"polygon_px\":[[0,0],[100,0],[100,80]],\"active\":true}]}")).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(201);

        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> config(node).path("vision").path("zones_version").asInt(0) == 1);
        JsonNode desired = JsonMapper.shared().readTree(zones.read(node).orElseThrow()).path("state").path("desired");
        assertThat(desired.path("schema").asString()).isEqualTo("zone-set/1");
        assertThat(desired.path("zones").get(0).path("polygon_px").toString()).isEqualTo("[0,0,100,0,100,80]");
        assertThat(config(node).path("version").asInt()).isEqualTo(2);
    }

    private JsonNode config(UUID node) {
        return JsonMapper.shared().readTree(gateway.readConfigShadow(node).orElseThrow()).path("state").path("desired");
    }
}
