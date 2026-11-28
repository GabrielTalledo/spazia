package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.CountingStatus;
import pe.edu.pucp.tesis.spazia.devices.ValidationCommands;
import pe.edu.pucp.tesis.spazia.devices.ValidationNodes;
import pe.edu.pucp.tesis.spazia.devices.ValidationResultReceived;

/**
 * Ejecuta las campañas de validación (FE-69, SPEC-024 R11): en cada sesión programada envía {@code run_validation_capture} al nodo y,
 * al llegar cada parte de {@code validation.v1} la acumula con {@link ValidationParts}, que guarda solo sumas por zona; nunca imágenes
 * ni muestras crudas. Si la orden vence sin resultado, la sesión pasa a {@code expired} y la campaña se completa con lo que hay (R12).
 */
@Component
class ValidationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(ValidationRunner.class);

    private final ValidationStore store;
    private final ValidationCommands commands;
    private final CountingStatus status;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ValidationParts parts;
    private final ValidationNodes nodes;

    ValidationRunner(ValidationStore store, ValidationCommands commands, CountingStatus status, TransactionTemplate tx, Clock clock,
                     ValidationParts parts, ValidationNodes nodes) {
        this.nodes = nodes;
        this.parts = parts;
        this.store = store;
        this.commands = commands;
        this.status = status;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${spazia.occupancy.validation.tick-ms:30000}",
            initialDelayString = "${spazia.occupancy.validation.tick-ms:30000}")
    void tick() {
        sendDue();
        tx.executeWithoutResult(s -> {
            store.expire(nodes.endedWithoutResult(store.awaitedCommands()));
            store.completeFinished();
        });
    }

    /** Envía las sesiones cuyo inicio llegó; una sesión sin conteo operativo se omite y queda para el siguiente ciclo. */
    int sendDue() {
        int sent = 0;
        for (UUID sessionId : store.dueSessions(clock.instant(), 20)) {
            try {
                if (tx.execute(s -> send(sessionId))) {
                    sent++;
                }
            } catch (RuntimeException e) {
                LOG.warn("No se pudo enviar la sesión de validación {}: {}", sessionId, e.getClass().getSimpleName());
            }
        }
        return sent;
    }

    private boolean send(UUID sessionId) {
        var session = store.sessionById(sessionId).orElse(null);
        var campaign = store.campaignOfSession(sessionId).orElse(null);
        if (session == null || campaign == null || !"scheduled".equals(session.state()) || !status.isOperational(campaign.nodeId())) {
            return false;
        }
        UUID commandId = commands.sendValidationCapture(campaign.nodeId(), sessionId, session.durationS(), campaign.everyS());
        if (store.markSent(sessionId, commandId) && "planned".equals(campaign.state())) {
            store.setCampaignState(campaign.campaignId(), "running");
        }
        return true;
    }

    /**
     * Parte de {@code validation.v1} que devices publica al persistir el mensaje. Se escucha en el mismo hilo y transacción de la
     * ingesta, solo con trabajo de base de datos: si falla o el núcleo cae no hay acuse y la cola la reentrega (INV-01), y una
     * repetida no suma dos veces (INV-02).
     */
    @EventListener
    void onResult(ValidationResultReceived event) {
        parts.accept(event);
    }
}
