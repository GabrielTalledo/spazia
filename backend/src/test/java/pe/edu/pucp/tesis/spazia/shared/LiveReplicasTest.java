package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.mock.web.MockServletContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.SpaziaApplication;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.Event;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.Session;
import pe.edu.pucp.tesis.spazia.shared.LiveTestSupport.SseClient;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/**
 * R21 (SPEC-006) y RNF-03 local: dos contextos de Spring sobre la misma base; la ingesta de la réplica B llega al cliente de la A.
 * Cubre cabeceras, {@code retry}, reanudación con {@code Last-Event-ID}, alcance por espacio, cierre por usuario y la latencia p95.
 */
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=3")
@AutoConfigureMockMvc
class LiveReplicasTest {

    private static ConfigurableApplicationContext replicaB;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    LiveStreams liveStreams;

    @Autowired
    Environment env;

    IngestFixture fx;

    @BeforeEach
    void setUp() {
        fx = new IngestFixture(jdbc);
        if (replicaB == null) {
            String url = env.getProperty("spring.datasource.url");
            replicaB = new SpringApplicationBuilder(SpaziaApplication.class)
                    .contextFactory(type -> new GenericWebApplicationContext(new MockServletContext()))
                    .initializers((org.springframework.context.ApplicationContextInitializer<ConfigurableApplicationContext>) ctx ->
                            TestPropertyValues.of("spring.datasource.url=" + url,
                                    "spring.datasource.username=" + env.getProperty("spring.datasource.username"),
                                    "spring.datasource.password=" + env.getProperty("spring.datasource.password"),
                                    "spring.flyway.enabled=false", "spring.datasource.hikari.maximum-pool-size=2").applyTo(ctx))
                    .run();
        }
    }

    @AfterAll
    static void stopReplica() {
        if (replicaB != null) {
            replicaB.close();
        }
    }

    private UUID ingest(UUID space, UUID node, Instant ts, double temperature) {
        String body = "{\"readings\":[{\"ts\":\"%s\",\"values\":{\"temperature\":{\"mean\":%s,\"min\":%s,\"max\":%s,\"n\":6}}}]}"
                .formatted(ts, temperature, temperature - 0.5, temperature + 0.5);
        NodeMessage m = fx.message(node, space, "readings", ts.plusSeconds(61), IngestFixture.uuid7(), ts.plusSeconds(60), "periodic", body);
        TransactionTemplate txB = replicaB.getBean(TransactionTemplate.class);
        List<NodeMessageHandler> handlersB = List.copyOf(replicaB.getBeansOfType(NodeMessageHandler.class).values());
        txB.execute(s -> IngestFixture.handler(handlersB, "readings").handle(m));
        return space;
    }

    private long version(UUID space) {
        Instant at = jdbc.sql("SELECT max(updated_at) FROM space_state WHERE space_id = ?").param(space)
                .query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
        return at.getEpochSecond() * 1_000_000L + at.getNano() / 1_000L;
    }

    private static boolean stateOf(Event e, UUID space) {
        return "state".equals(e.name()) && e.data().contains(space.toString());
    }

    @Test
    @DisplayName("R21: una ingesta en la réplica B llega como state a un cliente de la A, con no-store, retry de 2 a 5 s e id = versión")
    void ingestOnAReachesClientOnB() throws Exception {
        UUID space = fx.space(1);
        UUID node = fx.node(space);
        Session admin = LiveTestSupport.session(jdbc, "admin");
        try (SseClient client = new SseClient(mvc, admin.token(), null)) {
            assertThat(client.result.getResponse().getStatus()).isEqualTo(200);
            assertThat(client.header("Cache-Control")).isEqualTo("no-store");
            assertThat(client.header("Content-Type")).startsWith("text/event-stream");
            ingest(space, node, Instant.now().truncatedTo(ChronoUnit.MINUTES), 22);
            Event state = client.await(e -> stateOf(e, space), 5000);
            assertThat(state).as("evento state en la réplica A").isNotNull();
            assertThat(state.id()).isEqualTo(Long.toString(version(space)));
            Thread.sleep(100);
            assertThat(client.retry).isBetween(2000L, 5000L);
        }
    }

    @Test
    @DisplayName("R21/INV-05: con Last-Event-ID llegan solo los espacios permitidos con versión mayor; sin permiso no llega nada")
    void resumeSendsOnlyNewerAllowedSpaces() throws Exception {
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        UUID older = fx.space(1);
        ingest(older, fx.node(older), ts, 20);
        long afterOlder = version(older);
        UUID newer = fx.space(1);
        ingest(newer, fx.node(newer), ts, 25);
        UUID hidden = fx.space(1);
        ingest(hidden, fx.node(hidden), ts, 26);
        Session operator = LiveTestSupport.session(jdbc, "operator", older, newer);
        try (SseClient client = new SseClient(mvc, operator.token(), Long.toString(afterOlder))) {
            assertThat(client.await(e -> stateOf(e, newer), 5000)).as("estado más nuevo").isNotNull();
            Thread.sleep(500);
            assertThat(client.events).noneMatch(e -> stateOf(e, older)).noneMatch(e -> stateOf(e, hidden));
        }
    }

    @Test
    @DisplayName("DLT-028: closeUser cierra el flujo del usuario en menos de 5 s")
    void closeUserEndsTheStream() throws Exception {
        Session operator = LiveTestSupport.session(jdbc, "operator");
        try (SseClient client = new SseClient(mvc, operator.token(), null)) {
            liveStreams.closeUser(operator.userId());
            long start = System.nanoTime();
            while (!client.ended && System.nanoTime() - start < 5_000_000_000L) {
                Thread.sleep(20);
            }
            assertThat(client.ended).isTrue();
        }
    }

    @Test
    @DisplayName("RNF-03 (MEDIDO, local): ingesta→evento p95 ≤ 3 s en 200 ingestas")
    void ingestToEventLatencyP95() throws Exception {
        Session admin = LiveTestSupport.session(jdbc, "admin");
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        Map<UUID, Long> sentAt = new HashMap<>();
        try (SseClient client = new SseClient(mvc, admin.token(), null)) {
            for (int i = 0; i < 200; i++) {
                UUID space = fx.space(1);
                UUID node = fx.node(space);
                sentAt.put(space, System.nanoTime());
                ingest(space, node, ts, 20 + i % 5);
            }
            List<Long> millis = new ArrayList<>();
            for (Map.Entry<UUID, Long> e : sentAt.entrySet()) {
                Event ev = client.await(x -> stateOf(x, e.getKey()), 10_000);
                assertThat(ev).as("evento del espacio " + e.getKey()).isNotNull();
                millis.add(Math.max(0, (ev.nanos() - e.getValue()) / 1_000_000L));
            }
            millis.sort(Long::compare);
            long p95 = millis.get((int) Math.ceil(0.95 * millis.size()) - 1);
            System.out.println("RNF-03 local: p95 = " + p95 + " ms, máx = " + millis.get(millis.size() - 1) + " ms, n = " + millis.size());
            assertThat(p95).isLessThanOrEqualTo(3000L);
        }
    }
}
