package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.Event;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.Session;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.SseClient;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** R22 (ETag/304 de la serie de ocupación, invalidada por la ingesta) y R15/D-08 (el conteo en vivo avisa por SSE; el backfill no). */
@SpringBootTest
@AutoConfigureMockMvc
class OccupancyLiveAndEtagTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    private static String count(UUID zone, Instant ts, int value) {
        return """
                {"counts":[{"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":%d,"count_low":%d,"count_high":%d,
                 "quality":"ok","skip_reason":null,"model_version":"yolo-n@1.0.0"}]}""".formatted(zone, ts, value, value, value + 1);
    }

    private void ingest(IngestFixture fx, UUID node, UUID space, UUID zone, Instant ts, int value, String reason) {
        NodeMessage m = fx.message(node, space, "occupancy", ts.plusSeconds(5), IngestFixture.uuid7(), ts.plusSeconds(4), reason,
                count(zone, ts, value));
        tx.executeWithoutResult(s -> IngestFixture.handler(handlers, "occupancy").handle(m));
    }

    private MockHttpServletResponse call(String path, String token, String ifNoneMatch) throws Exception {
        var request = get(path).cookie(new Cookie("__Host-session", token));
        if (ifNoneMatch != null) {
            request.header("If-None-Match", ifNoneMatch);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    @Test
    @DisplayName("R22: la serie de ocupación da ETag y 304; tras una ingesta nueva la caché se invalida y el ETag cambia")
    void occupancySeriesEtagIsInvalidatedByIngest() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        Instant t0 = Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(30, ChronoUnit.MINUTES);
        ingest(fx, node, space, zone, t0, 3, "periodic");
        Session operator = LiveTestSupport.session(jdbc, "operator", space);
        String path = "/api/v1/spaces/" + space + "/occupancy/series?zone_id=" + zone + "&from=" + t0.minus(10, ChronoUnit.MINUTES)
                + "&to=" + t0.plus(20, ChronoUnit.MINUTES);
        MockHttpServletResponse first = call(path, operator.token(), null);
        assertThat(first.getStatus()).isEqualTo(200);
        String etag = first.getHeader("ETag");
        assertThat(etag).isNotBlank();
        assertThat(call(path, operator.token(), etag).getStatus()).isEqualTo(304);
        ingest(fx, node, space, zone, t0.plus(1, ChronoUnit.MINUTES), 9, "periodic");
        MockHttpServletResponse after = call(path, operator.token(), etag);
        assertThat(after.getStatus()).isEqualTo(200);
        assertThat(after.getHeader("ETag")).isNotEqualTo(etag);
    }

    @Test
    @DisplayName("D-08/R15: un conteo en vivo emite state al cliente del espacio; un backfill no emite nada")
    void liveCountNotifiesAndBackfillDoesNot() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        Session operator = LiveTestSupport.session(jdbc, "operator", space);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        try (SseClient client = new SseClient(mvc, operator.token(), null)) {
            ingest(fx, node, space, zone, now.minus(3, ChronoUnit.HOURS), 5, "backfill");
            Thread.sleep(1500);
            assertThat(client.events).noneMatch(e -> "state".equals(e.name()) && e.data().contains(space.toString()));
            ingest(fx, node, space, zone, now, 6, "periodic");
            Event state = client.await(e -> "state".equals(e.name()) && e.data().contains(space.toString()), 5000);
            assertThat(state).as("evento state por el conteo en vivo").isNotNull();
        }
    }
}
