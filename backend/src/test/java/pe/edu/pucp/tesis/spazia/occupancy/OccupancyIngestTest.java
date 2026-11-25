package pe.edu.pucp.tesis.spazia.occupancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** SPEC-006 R12 (conteos), INV-02, INV-03 e INV-18 sobre el manejador de {@code occupancy} (LOTE-F1-04 tarea 8). */
@SpringBootTest
class OccupancyIngestTest {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    IngestFixture fx;
    NodeMessageHandler occupancy;

    @BeforeEach
    void setUp() {
        fx = new IngestFixture(jdbc);
        occupancy = IngestFixture.handler(handlers, "occupancy");
    }

    private HandlerResult send(NodeMessage m) {
        return tx.execute(s -> occupancy.handle(m));
    }

    private static String count(UUID zone, Instant ts, Integer value) {
        if (value == null) {
            return """
                    {"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":null,"count_low":null,"count_high":null,
                     "quality":"skipped","skip_reason":"dark","model_version":null}""".formatted(zone, ts);
        }
        return """
                {"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":%d,"count_low":%d,"count_high":%d,
                 "quality":"ok","skip_reason":null,"model_version":"yolo-n@1.0.0"}""".formatted(zone, ts, value, value, value + 1);
    }

    private NodeMessage message(UUID node, UUID space, Instant received, Instant sent, String... counts) {
        return fx.message(node, space, "occupancy", received, IngestFixture.uuid7(), sent, "periodic",
                "{\"counts\":[" + String.join(",", counts) + "]}");
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    @Test
    @DisplayName("INV-02/R12: el mismo conteo enviado 3 veces deja 1 fila y 2 duplicados; la hora lleva n_valid y n_expected")
    void inv02ResendThreeTimesKeepsOneRow() {
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(4, ChronoUnit.HOURS);
        NodeMessage m = message(node, space, ts.plusSeconds(5), ts.plusSeconds(4), count(zone, ts, 7));
        int duplicates = 0;
        for (int k = 0; k < 3; k++) {
            duplicates += send(m).duplicates();
        }
        assertThat(duplicates).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM occupancy_count WHERE space_id = ?").param(space).query(Long.class).single())
                .isEqualTo(1);
        Map<String, Object> hour = jdbc.sql("SELECT n_valid, n_expected, max FROM occupancy_hour WHERE space_id = ?").param(space)
                .query().singleRow();
        assertThat(((Number) hour.get("n_valid")).intValue()).isEqualTo(1);
        assertThat(((Number) hour.get("n_expected")).intValue()).isEqualTo(60);
        assertThat(((Number) hour.get("max")).intValue()).isEqualTo(7);
    }

    @Test
    @DisplayName("INV-03: un conteo omitido se guarda nulo con su motivo, nunca 0, y no cuenta como válido")
    void inv03SkippedCountIsNullNeverZero() {
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        Instant ts = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(6, ChronoUnit.HOURS);
        send(message(node, space, ts.plusSeconds(65), ts.plusSeconds(64), count(zone, ts, null), count(zone, ts.plusSeconds(60), 4)));
        assertThat(jdbc.sql("SELECT count(*) FROM occupancy_count WHERE space_id = ? AND count IS NULL AND quality = 'skipped'")
                .param(space).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM occupancy_count WHERE space_id = ? AND count = 0").param(space)
                .query(Long.class).single()).isZero();
        Map<String, Object> hour = jdbc.sql("SELECT n_valid, mean FROM occupancy_hour WHERE space_id = ?").param(space)
                .query().singleRow();
        assertThat(((Number) hour.get("n_valid")).intValue()).isEqualTo(1);
        assertThat(((Number) hour.get("mean")).doubleValue()).isCloseTo(4.0, within(1e-4));
    }

    @Test
    @DisplayName("INV-18: con semilla fija, 200 secuencias de conteos, reenvíos y sustituciones dejan hora y día iguales a su recálculo")
    void inv18AggregatesEqualRecalculation() {
        Random random = new Random(20261125L);
        Instant start = LocalDate.now(LIMA).minusDays(2).atStartOfDay(LIMA).toInstant().minus(3, ChronoUnit.MINUTES);
        for (int seq = 0; seq < 200; seq++) {
            UUID space = fx.space();
            UUID zone = fx.zone(space);
            UUID node = fx.node(space);
            Map<Instant, NodeMessage> sent = new HashMap<>();
            for (int op = 0; op < 8; op++) {
                Instant ts = start.plus(random.nextInt(6), ChronoUnit.MINUTES);
                int choice = random.nextInt(3);
                if (choice == 1 && sent.containsKey(ts)) {
                    send(sent.get(ts));
                    continue;
                }
                boolean skewed = choice == 0 && random.nextBoolean();
                Instant received = ts.plusSeconds(5);
                Integer value = random.nextInt(4) == 0 ? null : random.nextInt(30);
                NodeMessage m = message(node, space, received, skewed ? received.minusSeconds(500) : received.minusSeconds(1),
                        count(zone, ts, value));
                sent.put(ts, m);
                send(m);
            }
            assertMatchesRecalculation(space);
        }
    }

    private void assertMatchesRecalculation(UUID space) {
        record Row(Instant ts, Integer count) {
        }
        List<Row> rows = jdbc.sql("SELECT ts, count FROM occupancy_count WHERE space_id = ?").param(space)
                .query((rs, i) -> new Row(rs.getObject(1, OffsetDateTime.class).toInstant(), (Integer) rs.getObject(2))).list();
        Map<Instant, List<Integer>> hours = new HashMap<>();
        Map<LocalDate, List<Row>> days = new HashMap<>();
        for (Row r : rows) {
            hours.computeIfAbsent(r.ts().truncatedTo(ChronoUnit.HOURS), k -> new ArrayList<>()).add(r.count());
            days.computeIfAbsent(LocalDate.ofInstant(r.ts(), LIMA), k -> new ArrayList<>()).add(r);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM occupancy_hour WHERE space_id = ?").param(space).query(Long.class).single())
                .isEqualTo(hours.size());
        hours.forEach((hour, counts) -> check(jdbc.sql("SELECT n_valid, mean, max FROM occupancy_hour WHERE space_id = ? AND hour = ?")
                .param(space).param(utc(hour)).query().singleRow(), counts));
        days.forEach((day, dayRows) -> {
            Map<String, Object> row = jdbc.sql("SELECT n_valid, mean, max, peak_hour, n_expected FROM occupancy_day "
                    + "WHERE space_id = ? AND day = ?").param(space).param(day).query().singleRow();
            check(row, dayRows.stream().map(Row::count).toList());
            long distinctHours = dayRows.stream().map(r -> r.ts().truncatedTo(ChronoUnit.HOURS)).distinct().count();
            assertThat(((Number) row.get("n_expected")).longValue()).isEqualTo(60 * distinctHours);
            dayRows.stream().filter(r -> r.count() != null)
                    .min((a, b) -> a.count().equals(b.count()) ? a.ts().compareTo(b.ts()) : b.count() - a.count())
                    .ifPresentOrElse(peak -> assertThat(((Number) row.get("peak_hour")).intValue())
                                    .isEqualTo(peak.ts().atZone(LIMA).getHour()),
                            () -> assertThat(row.get("peak_hour")).isNull());
        });
    }

    private static void check(Map<String, Object> row, List<Integer> counts) {
        List<Integer> valid = counts.stream().filter(c -> c != null).toList();
        assertThat(((Number) row.get("n_valid")).intValue()).isEqualTo(valid.size());
        if (valid.isEmpty()) {
            assertThat(row.get("mean")).isNull();
            assertThat(row.get("max")).isNull();
        } else {
            double mean = valid.stream().mapToInt(Integer::intValue).average().orElseThrow();
            assertThat(((Number) row.get("mean")).doubleValue()).isCloseTo(mean, within(1e-3));
            assertThat(((Number) row.get("max")).intValue()).isEqualTo(valid.stream().mapToInt(Integer::intValue).max().orElseThrow());
        }
    }
}
