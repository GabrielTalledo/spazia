package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.Event;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.Session;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.SseClient;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** D-08 L982 / INV-05: el estado de una orden llega como evento {@code command} solo a quien ve el espacio. */
@SpringBootTest
@AutoConfigureMockMvc
class CommandStreamTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    LiveStateNotifier notifier;

    @Test
    @DisplayName("D-08: commandChanged llega como evento command al operator del espacio y no al de otro espacio")
    void commandEventReachesOnlyTheSpace() throws Exception {
        IngestFixture fx = new IngestFixture(jdbc);
        UUID space = fx.space(1);
        UUID other = fx.space(1);
        UUID command = UUID.randomUUID();
        Session mine = LiveTestSupport.session(jdbc, "operator", space);
        Session stranger = LiveTestSupport.session(jdbc, "operator", other);
        try (SseClient own = new SseClient(mvc, mine.token(), null); SseClient foreign = new SseClient(mvc, stranger.token(), null)) {
            notifier.commandChanged(space, "{\"command_id\":\"" + command + "\",\"state\":\"succeeded\"}");
            Event event = own.await(e -> "command".equals(e.name()) && e.data().contains(command.toString()), 5000);
            assertThat(event).as("evento command del espacio propio").isNotNull();
            Thread.sleep(500);
            assertThat(foreign.events).noneMatch(e -> "command".equals(e.name()));
        }
    }
}
