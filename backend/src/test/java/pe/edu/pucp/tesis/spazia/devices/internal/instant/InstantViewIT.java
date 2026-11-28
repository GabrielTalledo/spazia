package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.Optional;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture.Person;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.SnapshotQuotaHalfReached;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SPEC-024 R3 a R8 (FE-103, CP-22, INV-07): la vista instantánea efímera, su plazo, su cuota y su estado de conteo. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class InstantViewIT {

    private static final String BODY = "{\"purpose\":\"view\",\"reason\":\"verify_occupancy\",\"max_width_px\":320}";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    DeviceGateway gateway;
    @Autowired
    InMemorySnapshotChannel channel;
    @Autowired
    ApplicationEvents events;

    UUID space;
    UUID node;
    Person operator;

    @BeforeEach
    void setUp() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        space = fx.space(1);
        node = fx.node(space);
        jdbc.sql("UPDATE node SET link_state = 'online' WHERE node_id = ?").param(node).update();
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"vision\":{\"enabled\":true}}}}");
        operator = SessionFixture.create(jdbc, "operator", space);
        channel.respondWith((n, c) -> Optional.of(new SnapshotChannel.Reply(jpeg(), false)));
    }

    private MockHttpServletResponse capture(Person who, String body) throws Exception {
        return mvc.perform(post("/api/v1/spaces/" + space + "/nodes/" + node + "/snapshots").cookie(new Cookie("__Host-session", who.token()))
                .header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
    }

    @Test
    @DisplayName("R3: el nodo responde con un JPEG, se entrega sin guardarse y con no-store; el tópico es el exacto")
    void deliversWithoutStoring() throws Exception {
        var res = capture(operator, BODY);
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getContentType()).isEqualTo("image/jpeg");
        assertThat(res.getHeader("Cache-Control")).contains("no-store");
        assertThat(channel.lastTopic()).contains(node.toString());
        assertThat(jdbc.sql("SELECT outcome FROM snapshot_request WHERE node_id = ?").param(node).query(String.class).single())
                .isEqualTo("delivered");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM information_schema.columns WHERE table_name = 'snapshot_request' AND data_type = 'bytea'
                """).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("R4: un nodo que calla da 504 y la orden queda vencida")
    void silentNodeTimesOut() throws Exception {
        channel.respondWith((n, c) -> Optional.empty());
        assertThat(capture(operator, BODY).getStatus()).isEqualTo(504);
        assertThat(jdbc.sql("SELECT outcome FROM snapshot_request WHERE node_id = ?").param(node).query(String.class).single())
                .isEqualTo("timeout");
        assertThat(jdbc.sql("SELECT state FROM command WHERE node_id = ?").param(node).query(String.class).single())
                .isEqualTo("expired");
    }

    @Test
    @DisplayName("R5: sin conteo operativo da 409 y no se publica ninguna orden")
    void notOperational() throws Exception {
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"vision\":{\"enabled\":false}}}}");
        assertThat(capture(operator, BODY).getStatus()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT count(*) FROM command WHERE node_id = ?").param(node).query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("R6: la séptima vista de la hora da 429 con Retry-After y el aviso de la mitad sale una vez")
    void quota() throws Exception {
        for (int i = 0; i < 6; i++) {
            assertThat(capture(operator, BODY).getStatus()).isEqualTo(200);
        }
        var res = capture(operator, BODY);
        assertThat(res.getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(res.getHeader("Retry-After"))).isPositive();
        assertThat(events.stream(SnapshotQuotaHalfReached.class).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("R7: el operador no puede pedir una vista para configurar zonas")
    void configIsAdminOnly() throws Exception {
        var res = capture(operator, "{\"purpose\":\"config\",\"reason\":\"zone_setup\",\"max_width_px\":320}");
        assertThat(res.getStatus()).isEqualTo(403);
    }

    /** JPEG mínimo con marcador SOF de 320 px de ancho. */
    private static byte[] jpeg() {
        byte[] head = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 4, 0, 0, (byte) 0xFF, (byte) 0xC0, 0, 0x11, 8, 0, (byte) 0xC8, 1, 0x40};
        byte[] out = new byte[600];
        System.arraycopy(head, 0, out, 0, head.length);
        out[out.length - 2] = (byte) 0xFF;
        out[out.length - 1] = (byte) 0xD9;
        return out;
    }
}
