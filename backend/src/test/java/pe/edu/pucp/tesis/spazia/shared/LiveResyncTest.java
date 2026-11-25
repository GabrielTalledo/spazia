package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.SseClient;

/** R21: sin NOTIFY durante el plazo (aquí 2 s en lugar de 45 s) el oyente reconecta y los clientes reciben resync; el latido SSE sale. */
@AutoConfigureMockMvc
@SpringBootTest(properties = {"spazia.live.stale-seconds=2", "spazia.live.notify-heartbeat-seconds=0",
        "spazia.live.sse-heartbeat-seconds=1", "spring.datasource.hikari.maximum-pool-size=3"})
class LiveResyncTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Test
    @DisplayName("R21: sin avisos en el plazo llega resync; el latido heartbeat llega por el flujo")
    void resyncWhenNothingArrives() throws Exception {
        LiveTestSupport.Session admin = LiveTestSupport.session(jdbc, "admin");
        try (SseClient client = new SseClient(mvc, admin.token(), null)) {
            assertThat(client.await(e -> "heartbeat".equals(e.name()), 3000)).as("heartbeat").isNotNull();
            assertThat(client.await(e -> "resync".equals(e.name()), 8000)).as("resync").isNotNull();
        }
    }
}
