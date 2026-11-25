package pe.edu.pucp.tesis.spazia.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;

/** SPEC-006 R12, R13, R15, R16 e INV-18 sobre el manejador de {@code readings} (LOTE-F1-04 tarea 7). */
@SpringBootTest
class ReadingsIngestTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    IngestFixture fx;
    NodeMessageHandler readings;

    @BeforeEach
    void setUp() {
        fx = new IngestFixture(jdbc);
        readings = IngestFixture.handler(handlers, "readings");
    }

    private HandlerResult send(NodeMessage m) {
        return tx.execute(s -> readings.handle(m));
    }

    private NodeMessage minute(UUID node, UUID space, Instant ts, Instant received, Instant sent, UUID msg, String reason,
                               String values) {
        String body = "{\"readings\":[{\"ts\":\"%s\",\"values\":{%s}}]}".formatted(ts, values);
        return fx.message(node, space, "readings", received, msg, sent, reason, body);
    }

    private static String stat(String code, double mean, int n) {
        return "\"%s\":{\"mean\":%s,\"min\":%s,\"max\":%s,\"n\":%d}".formatted(code, mean, mean - 0.5, mean + 0.5, n);
    }

    private long rows(UUID space, String where) {
        return jdbc.sql("SELECT count(*) FROM reading_minute WHERE space_id = ? " + where).param(space).query(Long.class).single();
    }

    @Test
    @DisplayName("RNF-06/R12: 1000 mensajes enviados 3 veces dejan 1000 filas por variable y 2000 duplicados por variable")
    void r12ThousandMessagesThreeTimes() {
        UUID space = fx.space(1, 2);
        UUID node = fx.node(space);
        Instant base = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(20, ChronoUnit.HOURS);
        int duplicates = 0;
        for (int i = 0; i < 1000; i++) {
            Instant ts = base.plus(i, ChronoUnit.MINUTES);
            NodeMessage m = minute(node, space, ts, ts.plusSeconds(61), ts.plusSeconds(60), IngestFixture.uuid7(), "periodic",
                    stat("temperature", 20 + i % 7, 6) + "," + stat("relative_humidity", 60, 6));
            for (int k = 0; k < 3; k++) {
                duplicates += send(m).duplicates();
            }
        }
        assertThat(rows(space, "AND variable_id = 1")).isEqualTo(1000);
        assertThat(rows(space, "AND variable_id = 2")).isEqualTo(1000);
        assertThat(duplicates).isEqualTo(2 * 2000);
    }

    @Test
    @DisplayName("X-01/R13: 119 s no marca, 121 s marca; la corregida reemplaza a la marcada y no al revés")
    void r13SkewRuleAndOneWaySubstitution() {
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(3, ChronoUnit.HOURS);
        Instant received = ts.plusSeconds(61);
        send(minute(node, space, ts, received, received.minusSeconds(119), IngestFixture.uuid7(), "periodic", stat("temperature", 20, 6)));
        assertThat(rows(space, "AND ts_skewed")).isZero();

        Instant ts2 = ts.plusSeconds(60);
        send(minute(node, space, ts2, ts2.plusSeconds(61), ts2.plusSeconds(61 - 121), IngestFixture.uuid7(), "periodic",
                stat("temperature", 45, 6)));
        assertThat(rows(space, "AND ts_skewed AND ts = '" + ts2 + "'")).isEqualTo(1);
        HandlerResult fixed = send(minute(node, space, ts2, ts2.plusSeconds(70), ts2.plusSeconds(65), IngestFixture.uuid7(), "periodic",
                stat("temperature", 21, 6)));
        assertThat(fixed.replaced()).isEqualTo(1);
        HandlerResult late = send(minute(node, space, ts2, ts2.plusSeconds(400), ts2, IngestFixture.uuid7(), "periodic",
                stat("temperature", 44, 6)));
        assertThat(late.duplicates()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT mean::float8 FROM reading_minute WHERE space_id = ? AND ts = ?").param(space)
                .param(ReadingTimes.utc(ts2)).query(Double.class).single()).isEqualTo(21.0);
        assertThat(rows(space, "AND ts_skewed")).isZero();
    }

    @Test
    @DisplayName("CP-04/R16: n = 0 con nulos se guarda como falta; el agregado lleva su n y nunca un 0 inventado")
    void r16MissingMinuteKeepsNulls() {
        UUID space = fx.space(1, 2);
        UUID node = fx.node(space);
        Instant hour = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.HOURS);
        String noData = "\"relative_humidity\":{\"mean\":null,\"min\":null,\"max\":null,\"n\":0}";
        send(minute(node, space, hour, hour.plusSeconds(61), hour.plusSeconds(60), IngestFixture.uuid7(), "periodic",
                stat("temperature", 20, 6) + "," + noData));
        send(minute(node, space, hour.plusSeconds(60), hour.plusSeconds(121), hour.plusSeconds(120), IngestFixture.uuid7(), "periodic",
                stat("temperature", 22, 4) + "," + noData));
        assertThat(rows(space, "AND variable_id = 2 AND n = 0 AND mean IS NULL AND min IS NULL AND max IS NULL")).isEqualTo(2);
        assertThat(rows(space, "AND (mean = 0 OR min = 0 OR max = 0)")).isZero();
        Map<String, Object> humidity = jdbc.sql("SELECT n, mean FROM reading_hour WHERE space_id = ? AND variable_id = 2")
                .param(space).query().singleRow();
        assertThat(humidity.get("n")).isEqualTo(0);
        assertThat(humidity.get("mean")).isNull();
        Map<String, Object> temp = jdbc.sql("SELECT n, mean FROM reading_hour WHERE space_id = ? AND variable_id = 1")
                .param(space).query().singleRow();
        assertThat(temp.get("n")).isEqualTo(10);
        assertThat(((Number) temp.get("mean")).doubleValue()).isCloseTo((20 * 6 + 22 * 4) / 10.0, within(1e-4));
    }

    @Test
    @DisplayName("R15: backfill y un ts con más de 2 periodos se guardan sin envío en vivo; el periódico reciente sí va en vivo")
    void r15LiveFlag() {
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS);
        assertThat(send(minute(node, space, ts, ts.plusSeconds(61), ts.plusSeconds(60), IngestFixture.uuid7(), "periodic",
                stat("temperature", 20, 6))).live()).isTrue();
        Instant ts2 = ts.plusSeconds(60);
        assertThat(send(minute(node, space, ts2, ts2.plusSeconds(61), ts2.plusSeconds(60), IngestFixture.uuid7(), "backfill",
                stat("temperature", 20, 6))).live()).isFalse();
        Instant ts3 = ts.plusSeconds(120);
        HandlerResult old = send(minute(node, space, ts3, ts3.plusSeconds(121), ts3.plusSeconds(120), IngestFixture.uuid7(), "periodic",
                stat("temperature", 20, 6)));
        assertThat(old.live()).isFalse();
        assertThat(old.created()).isEqualTo(1);
    }

    @Test
    @DisplayName("INV-18: con semilla fija, 200 secuencias de inserción, reenvío y sustitución dejan hora y día iguales a su recálculo")
    void inv18AggregatesEqualRecalculation() {
        Random random = new Random(20261125L);
        // Minutos que cruzan una hora y el cambio de día civil de Lima (05:00 UTC).
        Instant start = LocalDate.now(LIMA).minusDays(2).atStartOfDay(LIMA).toInstant().minus(3, ChronoUnit.MINUTES);
        for (int seq = 0; seq < 200; seq++) {
            UUID space = fx.space(1);
            UUID node = fx.node(space);
            Map<Instant, NodeMessage> sent = new HashMap<>();
            for (int op = 0; op < 8; op++) {
                Instant ts = start.plus(random.nextInt(6), ChronoUnit.MINUTES);
                int choice = random.nextInt(3);
                NodeMessage previous = sent.get(ts);
                if (choice == 1 && previous != null) {
                    send(previous);
                    continue;
                }
                boolean skewed = choice == 0 && random.nextBoolean();
                Instant received = ts.plusSeconds(61);
                int n = random.nextInt(4);
                String value = n == 0 ? "\"temperature\":{\"mean\":null,\"min\":null,\"max\":null,\"n\":0}"
                        : stat("temperature", 10 + random.nextInt(200) / 10.0, n);
                NodeMessage m = minute(node, space, ts, received, skewed ? received.minusSeconds(500) : received.minusSeconds(1),
                        IngestFixture.uuid7(), "periodic", value);
                sent.put(ts, m);
                send(m);
            }
            ReadingTimes.assertAggregatesMatchMinutes(jdbc, space, LIMA);
        }
    }
}
