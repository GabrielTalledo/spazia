package pe.edu.pucp.tesis.spazia.scheduling.internal;

import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;

/**
 * Cableado del planificador (D-16): descubre los manejadores que publican los módulos dueños de cada tipo (SPI de SD-09) y reclama
 * cada 30 s por réplica (AP-14). Con {@code spazia.scheduling.poll-enabled=false} la réplica no reclama.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(SchedulingProperties.class)
class SchedulingConfig {

    @Bean
    TaskEngine taskEngine(JdbcClient jdbc, TransactionTemplate tx, TaskStore tasks, RunStore runs,
                          ObjectProvider<ScheduledTaskHandler> handlers, Clock clock, SchedulingProperties props) {
        return new TaskEngine(jdbc, tx, tasks, runs, handlers.orderedStream().toList(), clock, props);
    }

    @Bean
    TaskPoller taskPoller(TaskEngine engine, SchedulingProperties props) {
        return new TaskPoller(engine, props);
    }

    /** Reclamo periódico; un fallo de la base se registra y la vuelta siguiente lo reintenta. */
    static class TaskPoller {

        private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(TaskPoller.class);

        private final TaskEngine engine;
        private final SchedulingProperties props;

        TaskPoller(TaskEngine engine, SchedulingProperties props) {
            this.engine = engine;
            this.props = props;
        }

        @Scheduled(fixedDelayString = "${spazia.scheduling.poll-interval-ms:30000}",
                initialDelayString = "${spazia.scheduling.poll-interval-ms:30000}")
        void poll() {
            if (!props.pollEnabled()) {
                return;
            }
            try {
                engine.tick();
            } catch (RuntimeException e) {
                LOG.warn("No se pudo completar la vuelta del planificador", e);
            }
        }
    }
}
