package pe.edu.pucp.tesis.spazia.shared.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.HopLog;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.databind.json.JsonMapper;

/** DLT-020: {@code sse_send} sale de la traza que trae el aviso, no de memoria de otra réplica; el aviso sin traza no marca nada. */
class LiveHubTraceTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    @Test
    @DisplayName("El aviso con traceparent marca sse_send con esa traza aunque la réplica no haya procesado el mensaje")
    void sseSendUsesTheTraceCarriedByTheNotice() throws Exception {
        SpaceAccessPolicy policy = mock(SpaceAccessPolicy.class);
        when(policy.check(any(), any())).thenReturn(SpaceAccessPolicy.Decision.ALLOWED);
        LiveHub hub = new LiveHub(new LiveProperties(0, 45, 1000, 3600), mock(JdbcClient.class), provider(policy),
                provider((LiveStateSource) null), JsonMapper.builder().build());
        Logger hopLogger = (Logger) LoggerFactory.getLogger(HopLog.LOGGER);
        // El MDC se lee en la hebra que registra (la del envío SSE), no en la de la prueba.
        ListAppender<ILoggingEvent> appender = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                event.getMDCPropertyMap();
                super.append(event);
            }
        };
        appender.start();
        hopLogger.addAppender(appender);
        try {
            hub.open(new UsernamePasswordAuthenticationToken(new Actor(UUID.randomUUID(), "admin"), null), null, null);
            String trace = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
            hub.onStateChanged(UUID.randomUUID(), 42L, trace);
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (appender.list.isEmpty() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getMDCPropertyMap()).containsEntry("hop", "sse_send")
                    .containsEntry("traceparents", trace).containsEntry("version", "42");
            hub.onStateChanged(UUID.randomUUID(), 43L, null);
            Thread.sleep(200);
            assertThat(appender.list).as("sin traza no hay con qué unir la marca").hasSize(1);
        } finally {
            hopLogger.detachAppender(appender);
            hub.destroy();
        }
    }
}
