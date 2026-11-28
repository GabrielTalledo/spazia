package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import jakarta.servlet.http.Cookie;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.audit.SessionFixture;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** INV-07: ni la vista instantánea ni un registro descuidado del canal dejan la imagen en la salida. */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SnapshotLogSweepIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    DeviceGateway gateway;
    @Autowired
    InMemorySnapshotChannel channel;

    @Test
    @DisplayName("INV-07: cero coincidencias de FFD8FF y data:image en los registros")
    void noImageInLogs(CapturedOutput output) throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        jdbc.sql("UPDATE node SET link_state = 'online' WHERE node_id = ?").param(node).update();
        gateway.writeConfigShadow(node, "{\"state\":{\"desired\":{\"vision\":{\"enabled\":true}}}}");
        byte[] jpeg = new byte[6000];
        byte[] head = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 4, 0, 0, (byte) 0xFF, (byte) 0xC0, 0, 0x11, 8, 0,
                (byte) 0xC8, 1, 0x40};
        System.arraycopy(head, 0, jpeg, 0, head.length);
        channel.respondWith((n, c) -> Optional.of(new SnapshotChannel.Reply(jpeg, false)));
        var operator = SessionFixture.create(jdbc, "operator", space);

        var res = mvc.perform(post("/api/v1/spaces/" + space + "/nodes/" + node + "/snapshots")
                .cookie(new Cookie("__Host-session", operator.token())).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content("{\"purpose\":\"view\",\"reason\":\"verify_occupancy\",\"max_width_px\":320}")).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);

        var log = LoggerFactory.getLogger(SnapshotLogSweepIT.class.getPackageName() + ".Sweep");
        log.warn("cuerpo {}", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg));
        log.warn("bytes {}", "FFD8FF".repeat(1000));

        assertThat(output.getAll()).doesNotContainIgnoringCase("FFD8FF").doesNotContain("data:image", "/9j/");
    }
}
