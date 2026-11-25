package pe.edu.pucp.tesis.spazia.telemetry.internal;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.LiveStateSource;

/**
 * Entrega al flujo en vivo el {@code CurrentConditions} completo de un espacio (D-08, RF-07): la misma consulta de {@code /current},
 * leída tras la ventana de agrupación, para que el cliente no tenga que reconsultar.
 */
@Component
class LiveStateReader implements LiveStateSource {

    private final TelemetryQuery query;

    LiveStateReader(TelemetryQuery query) {
        this.query = query;
    }

    @Override
    public Optional<Map<String, Object>> current(UUID spaceId) {
        return query.profile(spaceId).map(profile -> TelemetryController.currentView(query.current(spaceId, profile)));
    }
}
