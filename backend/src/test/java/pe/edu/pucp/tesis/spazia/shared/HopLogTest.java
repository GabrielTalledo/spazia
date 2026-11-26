package pe.edu.pucp.tesis.spazia.shared;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** DLT-020: el salto NOTIFY lleva la traza del mensaje en curso y la versión; el envío SSE lleva todas las de la ventana. */
@SpringBootTest
class HopLogTest {

    private static final String TRACE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Autowired
    LiveStateNotifier notifier;

    @Test
    @DisplayName("DLT-020: stateChanged marca notify con traceparent y version, y deja la traza pendiente del espacio")
    void notifyMarkCarriesTraceAndVersion() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(HopLog.LOGGER);
        logger.addAppender(appender);
        UUID space = UUID.randomUUID();
        MDC.put("traceparent", TRACE);
        try {
            notifier.stateChanged(space, Instant.now());
            assertThat(appender.list).hasSize(1);
            var mdc = appender.list.get(0).getMDCPropertyMap();
            assertThat(mdc).containsEntry("hop", "notify").containsEntry("traceparent", TRACE).containsKey("version");
            assertThat(HopLog.drain(space)).containsExactly(TRACE);
            assertThat(HopLog.drain(space)).isEmpty();
        } finally {
            MDC.remove("traceparent");
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("DLT-020: markAll une los traceparent de la ventana en una línea y sin traza no emite")
    void markAllJoinsWindowTraces() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(HopLog.LOGGER);
        logger.addAppender(appender);
        try {
            HopLog.mark("commit", null, 1L, null);
            HopLog.markAll("sse_send", java.util.List.of("a", "b"), 1_700_000_000_000L, 5L);
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getMDCPropertyMap()).containsEntry("hop", "sse_send")
                    .containsEntry("traceparents", "a,b").containsEntry("version", "5");
        } finally {
            logger.detachAppender(appender);
        }
    }
}
