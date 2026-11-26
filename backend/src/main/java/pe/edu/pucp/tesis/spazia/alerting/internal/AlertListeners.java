package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Clock;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.NodeStatusChanged;
import pe.edu.pucp.tesis.spazia.devices.ThresholdCrossed;
import pe.edu.pucp.tesis.spazia.occupancy.OccupancyLevelChanged;

/**
 * Disparadores de la evaluación (RF-12): el cruce de umbral que informa el nodo, el cambio de nivel de ocupación, el estado del enlace
 * y una evaluación periódica que cumple las permanencias con el reloj aunque no llegue ningún mensaje (X-11).
 */
@Component
class AlertListeners {

    private final AlertEngine engine;
    private final Clock clock;

    AlertListeners(AlertEngine engine, Clock clock) {
        this.engine = engine;
        this.clock = clock;
    }

    @EventListener
    void onCrossing(ThresholdCrossed e) {
        engine.evaluateSpace(e.spaceId(), clock.instant(), new RuleSignals.Crossing(e.variable(), e.direction(), e.value()));
    }

    @EventListener
    void onOccupancy(OccupancyLevelChanged e) {
        engine.evaluateSpace(e.spaceId(), clock.instant(), null);
    }

    @EventListener
    void onNodeStatus(NodeStatusChanged e) {
        if ("offline".equals(e.state()) || "online".equals(e.state())) {
            engine.nodeSilence(e.spaceId(), "offline".equals(e.state()), clock.instant());
        }
    }

    @Scheduled(fixedDelayString = "${spazia.alerting.evaluate-interval-ms:15000}",
            initialDelayString = "${spazia.alerting.evaluate-interval-ms:15000}")
    void tick() {
        engine.evaluateAll();
    }
}
