package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertAccess.AlertException;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertStore.AlertRow;

/**
 * Acciones de la persona sobre una alerta (FE-44, RF-12): reconocer, silenciar y cerrar. Cada una bloquea la fila, valida el estado y
 * deja su registro de auditoría con la persona (X-11, DLT-019). La severidad alta nunca se silencia (DLT-015, {@code ck_alert_silence}).
 */
@Service
class AlertService {

    private final AlertStore store;
    private final AlertTransitions transitions;
    private final TransactionTemplate tx;
    private final Clock clock;

    AlertService(AlertStore store, AlertTransitions transitions, TransactionTemplate tx, Clock clock) {
        this.store = store;
        this.transitions = transitions;
        this.tx = tx;
        this.clock = clock;
    }

    private AlertRow locked(UUID spaceId, UUID alertId) {
        return store.byIdLocked(spaceId, alertId).orElseThrow(() -> new AlertException(404, null, null));
    }

    AlertRow acknowledge(UUID spaceId, UUID alertId, UUID actor) {
        return tx.execute(s -> {
            AlertRow a = locked(spaceId, alertId);
            if (!"open".equals(a.state())) {
                throw new AlertException(409, "alert_not_open", "Solo se puede reconocer una alerta abierta; esta ya está "
                        + stateText(a.state()) + ".");
            }
            Instant now = clock.instant();
            store.acknowledge(alertId, actor, now);
            transitions.publish(spaceId, alertId, "acknowledged", actor, false, now);
            return store.byId(spaceId, alertId).orElseThrow();
        });
    }

    AlertRow silence(UUID spaceId, UUID alertId, UUID actor, int minutes) {
        return tx.execute(s -> {
            AlertRow a = locked(spaceId, alertId);
            if ("high".equals(a.severity())) {
                throw new AlertException(409, "high_severity_never_silenced",
                        "Una alerta de severidad alta no se puede silenciar: debe seguir visible hasta atenderla.");
            }
            if ("closed".equals(a.state())) {
                throw new AlertException(409, "alert_closed", "La alerta ya está cerrada.");
            }
            Instant now = clock.instant();
            store.silence(alertId, now.plusSeconds(minutes * 60L), now);
            transitions.publish(spaceId, alertId, "silenced", actor, true, now);
            return store.byId(spaceId, alertId).orElseThrow();
        });
    }

    /** Cierre manual del episodio (matriz 02 §3.2); si la condición sigue, la evaluación puede abrir un episodio nuevo. */
    AlertRow close(UUID spaceId, UUID alertId, UUID actor) {
        return tx.execute(s -> {
            AlertRow a = locked(spaceId, alertId);
            if ("closed".equals(a.state())) {
                throw new AlertException(409, "alert_closed", "La alerta ya está cerrada.");
            }
            Instant now = clock.instant();
            store.update(alertId, "closed", null, now, now);
            transitions.publish(spaceId, alertId, "closed", actor, false, now);
            return store.byId(spaceId, alertId).orElseThrow();
        });
    }

    private static String stateText(String state) {
        return switch (state) {
            case "acknowledged" -> "reconocida";
            case "closing" -> "en cierre";
            default -> "cerrada";
        };
    }
}
