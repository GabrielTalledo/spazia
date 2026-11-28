package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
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
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** ADR-0024: la configuración de conteo respeta los límites del agente que corre en el nodo. */
@SpringBootTest
@AutoConfigureMockMvc
class NodeConfigAgentParamsIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    InMemoryDeviceGateway gateway;

    @Test
    @DisplayName("every_s bajo el mínimo del agente da 422 y una referencia sin resolver da 409")
    void agentLimits() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        var admin = SessionFixture.create(jdbc, "admin", space);
        String sha = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        String version = "9.9." + (System.nanoTime() % 1_000_000);
        jdbc.sql("""
                INSERT INTO agent_release (agent_release_id, version, artifact_key, size_bytes, sha256, min_agent_version, manifest,
                    counter, params_schema, params_schema_sha256)
                VALUES (gen_random_uuid(), ?, 'k', 1, ?, '1.0.0', decode('00', 'hex'),
                    (SELECT coalesce(max(counter), 0) + 1 FROM agent_release),
                    '{"type":"object","properties":{"every_s":{"type":"integer","minimum":10}}}'::jsonb, ?)
                """).param(version).param(sha).param(sha).update();
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"version\":1}}}");

        gateway.report(node, ref(version, sha));
        var low = send(admin.token(), node);
        assertThat(low.getStatus()).isEqualTo(422);
        assertThat(low.getContentAsString()).contains("/vision/every_s");

        gateway.report(node, ref("0.0.1", sha));
        assertThat(send(admin.token(), node).getStatus()).isEqualTo(409);
    }

    private static String ref(String version, String sha) {
        return "{\"agent_params_schema_ref\":{\"version\":\"" + version + "\",\"sha256\":\"" + sha + "\"}}";
    }

    private MockHttpServletResponse send(String token, UUID node) throws Exception {
        String body = """
                {"schema":"node-config/2","version":2,"sampling":{"read_every_s":10},
                 "publishing":{"every_s":60,"idle_every_s":300,"on_change":true,"heartbeat_every_s":300},
                 "schedule":{"active":"07:00-22:00","tz":"America/Lima"},
                 "alarms":{"local_display":true,"local_sound":true},"display":{"page_every_s":8},
                 "vision":{"enabled":true,"every_s":6,"model":"people@1.3.0","zones_version":1}}
                """;
        return mvc.perform(put("/api/v1/nodes/" + node + "/config").cookie(new Cookie("__Host-session", token))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse();
    }
}
