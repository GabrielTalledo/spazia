package pe.edu.pucp.tesis.spazia.operations.internal.session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Barrido que vence las sesiones de mantenimiento cuyo plazo pasó (SPEC-030 R12: a lo sumo 1 min después) y audita cada una; es
 * seguro con varias réplicas ({@code SKIP LOCKED}) y se apaga con {@code spazia.operations.maintenance-session.sweep-enabled=false}.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "spazia.operations.maintenance-session.sweep-enabled", havingValue = "true", matchIfMissing = true)
class MaintenanceSessionSweep {

    private static final Logger LOG = LoggerFactory.getLogger(MaintenanceSessionSweep.class);

    private final MaintenanceSessionService sessions;

    MaintenanceSessionSweep(MaintenanceSessionService sessions) {
        this.sessions = sessions;
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 11000)
    void expire() {
        try {
            sessions.sweep();
        } catch (RuntimeException e) {
            LOG.warn("Barrido de sesiones de mantenimiento fallido; se reintenta en 30 s", e);
        }
    }
}
