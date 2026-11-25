package pe.edu.pucp.tesis.spazia.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;

/** X-04 (estado monótono con desempate determinista), INV-03 (banda nula sin valor) y R15 (aviso en vivo solo si sale en vivo). */
@SpringBootTest
class SpaceStateTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    DataSource dataSource;

    @Autowired
    List<NodeMessageHandler> handlers;

    IngestFixture fx;
    NodeMessageHandler readings;

    @BeforeEach
    void setUp() {
        fx = new IngestFixture(jdbc);
        readings = IngestFixture.handler(handlers, "readings");
    }

    private void send(UUID node, UUID space, Instant ts, Instant sent, String reason, String values) {
        Instant received = ts.plusSeconds(61);
        String body = "{\"readings\":[{\"ts\":\"%s\",\"values\":{%s}}]}".formatted(ts, values);
        NodeMessage m = fx.message(node, space, "readings", received, IngestFixture.uuid7(), sent, reason, body);
        tx.execute(s -> readings.handle(m));
    }

    private static String temp(double mean, int n) {
        return "\"temperature\":{\"mean\":%s,\"min\":%s,\"max\":%s,\"n\":%d}".formatted(mean, mean - 0.5, mean + 0.5, n);
    }

    private Map<String, Object> state(UUID space) {
        return jdbc.sql("SELECT value::float8 AS value, category, ts, updated_at FROM space_state WHERE space_id = ? AND variable_id = 1")
                .param(space).query().singleRow();
    }

    private static long micros(Object updatedAt) {
        Instant i = updatedAt instanceof java.sql.Timestamp t ? t.toInstant() : ((OffsetDateTime) updatedAt).toInstant();
        return i.getEpochSecond() * 1_000_000L + i.getNano() / 1_000L;
    }

    @Test
    @DisplayName("X-04: el mismo minuto en orden inverso (marcada y corregida) deja el mismo estado; un duplicado no cambia updated_at")
    void sameMinuteInEitherOrderLeavesSameState() {
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        Instant received = ts.plusSeconds(61);
        UUID a = fx.space(1);
        UUID nodeA = fx.node(a);
        send(nodeA, a, ts, received.minusSeconds(300), "periodic", temp(40, 6));
        send(nodeA, a, ts, received.minusSeconds(60), "periodic", temp(20, 6));
        UUID b = fx.space(1);
        UUID nodeB = fx.node(b);
        send(nodeB, b, ts, received.minusSeconds(60), "periodic", temp(20, 6));
        send(nodeB, b, ts, received.minusSeconds(300), "periodic", temp(40, 6));
        Map<String, Object> first = state(a);
        assertThat(first.get("value")).isEqualTo(20.0);
        assertThat(first.get("category")).isEqualTo("comfortable");
        assertThat(state(b).get("value")).isEqualTo(first.get("value"));
        assertThat(state(b).get("ts")).isEqualTo(first.get("ts"));

        Object before = state(b).get("updated_at");
        send(nodeB, b, ts, received.minusSeconds(60), "periodic", temp(20, 6));
        assertThat(state(b).get("updated_at")).isEqualTo(before);
    }

    @Test
    @DisplayName("X-04/INV-03: un minuto más viejo no pisa al nuevo; un minuto sin dato deja valor y banda nulos")
    void olderMinuteLosesAndMissingMinuteHasNoBand() {
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        send(node, space, ts, ts.plusSeconds(60), "periodic", temp(30, 6));
        send(node, space, ts.minusSeconds(60), ts.plusSeconds(60), "periodic", temp(10, 6));
        assertThat(state(space).get("value")).isEqualTo(30.0);
        assertThat(state(space).get("category")).isEqualTo("hot");
        send(node, space, ts.plusSeconds(60), ts.plusSeconds(120), "periodic",
                "\"temperature\":{\"mean\":null,\"min\":null,\"max\":null,\"n\":0}");
        assertThat(state(space).get("value")).isNull();
        assertThat(state(space).get("category")).isNull();
    }

    @Test
    @DisplayName("R15: el envío periódico avisa por spazia_live con la versión de la fila; backfill actualiza el estado sin avisar")
    void notifiesOnlyLiveMessages() throws SQLException {
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        try (Connection listener = dataSource.getConnection()) {
            try (Statement st = listener.createStatement()) {
                st.execute("LISTEN spazia_live");
            }
            PGConnection pg = listener.unwrap(PGConnection.class);
            send(node, space, ts.minusSeconds(60), ts, "backfill", temp(15, 6));
            assertThat(state(space).get("value")).isEqualTo(15.0);
            assertThat(notificationsFor(pg, space)).isEmpty();

            send(node, space, ts, ts.plusSeconds(60), "periodic", temp(22, 6));
            List<String> live = notificationsFor(pg, space);
            assertThat(live).hasSize(1);
            assertThat(live.get(0)).contains("\"kind\":\"state\"").contains("\"version\":" + micros(state(space).get("updated_at")));
            try (Statement st = listener.createStatement()) {
                st.execute("UNLISTEN spazia_live");
            }
        }
    }

    private static List<String> notificationsFor(PGConnection pg, UUID space) throws SQLException {
        List<String> found = new ArrayList<>();
        PGNotification[] all = pg.getNotifications(1000);
        if (all != null) {
            for (PGNotification n : all) {
                if (n.getParameter().contains(space.toString())) {
                    found.add(n.getParameter());
                }
            }
        }
        return found;
    }
}
