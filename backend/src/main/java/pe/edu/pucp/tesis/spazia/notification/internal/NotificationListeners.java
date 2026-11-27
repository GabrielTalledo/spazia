package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Clock;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.booking.ClosureScheduled;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;

/**
 * Oyentes de eventos de otros módulos (RF-13, NE-03, FE-09). Corren después de que la alerta o el cierre quedaron confirmados en la
 * base (INV-10) y en una transacción propia; el registro de publicaciones de Spring Modulith reintenta los que fallan.
 */
@Component
class NotificationListeners {

    private final NotificationPlanner planner;
    private final Clock clock;

    NotificationListeners(NotificationPlanner planner, Clock clock) {
        this.planner = planner;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void onAlert(AlertChanged e) {
        planner.onAlert(e, clock.instant());
    }

    @ApplicationModuleListener
    void onClosure(ClosureScheduled e) {
        planner.onClosure(e, clock.instant());
    }

    @ApplicationModuleListener
    void onReport(ReportReady e) {
        planner.onReport(e, clock.instant());
    }
}
