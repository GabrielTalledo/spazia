package pe.edu.pucp.tesis.spazia.devices.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;

/** SPEC-006 R16 a R19, R28, R45 y INV-02/INV-06: validación, resolución del espacio en el servidor e idempotencia. */
@SpringBootTest
class IngestPipelineTest {

    @Autowired
    MessageProcessor processor;

    @Autowired
    JdbcClient jdbc;

    private UUID node(boolean assigned) {
        UUID node = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version)
                VALUES (:id, :id::text, 'rpi5', false, true, 'active', '1.0.0', 1)
                """).param("id", node).update();
        if (assigned) {
            UUID space = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                    VALUES (:s, 'Cancha', :slug, 'court', 20, '{}'::jsonb, '#112233', false, 'active')
                    """).param("s", space).param("slug", space.toString().replace("-", "").substring(0, 10)).update();
            jdbc.sql("""
                    INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid)
                    VALUES (gen_random_uuid(), :n, :s, tstzrange(now() - interval '1 day', NULL))
                    """).param("n", node).param("s", space).update();
        }
        return node;
    }

    private static String event(UUID node, UUID msg, String extra) {
        return """
                {"node_id":"%s","kind":"event","received_at":%d,"space_id":"%s","v":1,"msg_id":"%s",
                 "sent_at":"%s","config_version":7,"reason":"on_change","code":"sensor_fault","ts":"%s","detail":{}%s}
                """.formatted(node, System.currentTimeMillis(), UUID.randomUUID(), msg, now(), now(), extra);
    }

    static String now() {
        return Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
    }

    static UUID uuid7() {
        return UUID.fromString("0193a5bd-0000-7000-a000-" + String.format("%012x", java.util.concurrent.ThreadLocalRandom.current().nextLong(1L << 47)));
    }

    private long events(UUID node) {
        return jdbc.sql("SELECT count(*) FROM node_event WHERE node_id = :n").param("n", node).query(Long.class).single();
    }

    @Test
    @DisplayName("INV-02: el mismo evento cinco veces deja una sola fila")
    void repeatedEventIsStoredOnce() {
        UUID node = node(true);
        String body = event(node, uuid7(), "");
        for (int i = 0; i < 5; i++) {
            assertThat(processor.process(body, Map.of(), null).accepted()).isTrue();
        }
        assertThat(events(node)).isEqualTo(1);
    }

    @Test
    @DisplayName("R14/R47: el registro del rechazo por esquema lleva el msg_id en el MDC")
    void schemaInvalidLogCarriesMsgId() {
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(IngestPipeline.class);
        logger.addAppender(appender);
        try {
            UUID msg = uuid7();
            String body = event(node(true), msg, "").replace("\"code\":\"sensor_fault\",", "");
            var result = processor.process(body, Map.of(), null);
            assertThat(result.reason()).isEqualTo(RejectReason.SCHEMA_INVALID);
            assertThat(appender.list).anyMatch(e -> e.getFormattedMessage().contains("schema_invalid")
                    && msg.toString().equals(e.getMDCPropertyMap().get("msg_id")));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("DLT-020: un evento ingerido deja las marcas de ingesta, cola, consumidor y commit con su traceparent")
    void ingestedMessageLeavesHopMarks() {
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(pe.edu.pucp.tesis.spazia.shared.HopLog.LOGGER);
        logger.addAppender(appender);
        try {
            String trace = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
            String body = event(node(true), uuid7(), ",\"traceparent\":\"" + trace + "\"");
            assertThat(processor.process(body, Map.of(), Instant.now()).accepted()).isTrue();
            var hops = appender.list.stream().filter(e -> trace.equals(e.getMDCPropertyMap().get("traceparent")))
                    .map(e -> e.getMDCPropertyMap().get("hop")).toList();
            assertThat(hops).containsExactly("ingest", "sqs_sent", "consumer_recv", "commit");
            assertThat(appender.list).allSatisfy(e -> assertThat(e.getMDCPropertyMap().get("t_ms")).matches("[0-9]{13}"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("INV-06: un nodo inexistente se rechaza con unknown_node y el space_id del cuerpo se ignora")
    void unknownNodeRejectedAndBodySpaceIgnored() {
        var result = processor.process(event(UUID.randomUUID(), uuid7(), ""), Map.of(), null);
        assertThat(result.accepted()).isFalse();
        assertThat(result.reason()).isEqualTo(RejectReason.UNKNOWN_NODE);
    }

    @Test
    @DisplayName("R18: un nodo sin asignación vigente se rechaza con unassigned_node")
    void unassignedNodeRejected() {
        UUID node = node(false);
        var result = processor.process(event(node, uuid7(), ""), Map.of(), null);
        assertThat(result.reason()).isEqualTo(RejectReason.UNASSIGNED_NODE);
        assertThat(events(node)).isZero();
    }

    @Test
    @DisplayName("R16: un cuerpo que no cumple el esquema se rechaza con schema_invalid")
    void invalidBodyRejected() {
        UUID node = node(true);
        var wrongKind = processor.process(event(node, uuid7(), "").replace("sensor_fault", "nope"), Map.of(), null);
        assertThat(wrongKind.reason()).isEqualTo(RejectReason.SCHEMA_INVALID);
        assertThat(processor.process("no es json", Map.of(), null).reason()).isEqualTo(RejectReason.SCHEMA_INVALID);
    }

    @Test
    @DisplayName("R45: la presencia es monótona y un evento más antiguo no pisa al más nuevo")
    void presenceIsMonotonic() {
        UUID node = node(true);
        long now = System.currentTimeMillis();
        processor.process(presence(node, "connected", now), Map.of(), null);
        processor.process(presence(node, "disconnected", now - 60_000), Map.of(), null);
        assertThat(jdbc.sql("SELECT presence_event FROM node WHERE node_id = :n").param("n", node).query(String.class).single())
                .isEqualTo("connected");
        processor.process(presence(node, "disconnected", now + 1_000), Map.of(), null);
        assertThat(jdbc.sql("SELECT presence_event FROM node WHERE node_id = :n").param("n", node).query(String.class).single())
                .isEqualTo("disconnected");
    }

    private static String presence(UUID node, String event, long timestamp) {
        return """
                {"node_id":"%s","kind":"presence","presence_event":"%s","received_at":%d,"timestamp":%d}
                """.formatted(node, event, System.currentTimeMillis(), timestamp);
    }

    @Autowired
    LinkService link;

    @Test
    @DisplayName("R48: el primer mensaje que no es latido devuelve el nodo de offline a online y el barrido no lo vuelve a cortar")
    void anyMessageRevivesTheLink() {
        UUID node = node(true);
        jdbc.sql("UPDATE node SET link_state = 'offline', last_seen_at = now() - interval '2 hours' WHERE node_id = ?").param(node).update();
        assertThat(processor.process(event(node, uuid7(), ""), Map.of(), null).accepted()).isTrue();
        assertThat(jdbc.sql("SELECT link_state FROM node WHERE node_id = ?").param(node).query(String.class).single()).isEqualTo("online");
        link.sweepOffline();
        assertThat(jdbc.sql("SELECT link_state FROM node WHERE node_id = ?").param(node).query(String.class).single()).isEqualTo("online");
    }
}
