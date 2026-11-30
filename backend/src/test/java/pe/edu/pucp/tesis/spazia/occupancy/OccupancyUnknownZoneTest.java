package pe.edu.pucp.tesis.spazia.occupancy;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import pe.edu.pucp.tesis.spazia.devices.RejectReason;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/** DPR-119 (EV-139): un conteo con zona ajena al espacio se rechaza con {@code unknown_zone} y queda en el registro; los demás se guardan. */
@SpringBootTest
class OccupancyUnknownZoneTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    List<NodeMessageHandler> handlers;

    private static String count(UUID zone, Instant ts) {
        return """
                {"seq":1,"zone_id":"%s","zone_version":1,"ts":"%s","count":3,"count_low":3,"count_high":4,
                 "quality":"ok","skip_reason":null,"model_version":"yolo-n@1.0.0"}""".formatted(zone, ts);
    }

    @Test
    @DisplayName("DPR-119: zona desconocida = motivo unknown_zone y WARN con node_id y zone_id; el conteo válido se guarda")
    void unknownZoneIsRejectedVisibly() {
        IngestFixture fx = new IngestFixture(jdbc);
        NodeMessageHandler occupancy = IngestFixture.handler(handlers, "occupancy");
        UUID space = fx.space();
        UUID zone = fx.zone(space);
        UUID node = fx.node(space);
        UUID foreign = fx.zone(fx.space());
        Instant ts = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(3, ChronoUnit.HOURS);
        var m = fx.message(node, space, "occupancy", ts.plusSeconds(5), IngestFixture.uuid7(), ts.plusSeconds(4), "periodic",
                "{\"counts\":[" + count(zone, ts) + "," + count(foreign, ts) + "]}");

        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Logger logger = (Logger) LoggerFactory.getLogger("pe.edu.pucp.tesis.spazia.occupancy.internal.OccupancyHandler");
        logger.addAppender(appender);
        HandlerResult result;
        try {
            result = tx.execute(s -> occupancy.handle(m));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(result.created()).isEqualTo(1);
        assertThat(result.rejected()).containsExactly(RejectReason.UNKNOWN_ZONE);
        assertThat(jdbc.sql("SELECT count(*) FROM occupancy_count WHERE space_id = ?").param(space).query(Long.class).single())
                .isEqualTo(1);
        assertThat(appender.list).anyMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN
                && e.getFormattedMessage().contains("unknown_zone") && e.getFormattedMessage().contains(node.toString())
                && e.getFormattedMessage().contains(foreign.toString()));
    }
}
