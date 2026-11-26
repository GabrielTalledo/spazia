package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Signal;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Step;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertStore.AlertRow;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;

/**
 * Evalúa las reglas de un espacio y avanza sus alertas (RF-12, F-02, INV-11): lee la señal de cada regla, decide con
 * {@link AlertLifecycle} y aplica el paso con el índice único como última defensa (una abierta por espacio y regla, AP-10). Lo llaman el
 * cruce de umbral del nodo, el cambio de nivel de ocupación, el estado del enlace y la evaluación periódica; con silencio total sigue
 * corriendo la periódica, así que la permanencia de salida se cumple con el reloj (X-11).
 */
@Service
class AlertEngine {

    private static final Logger LOG = LoggerFactory.getLogger(AlertEngine.class);

    private final RuleStore rules;
    private final AlertStore alerts;
    private final RuleSignals signals;
    private final AlertTransitions transitions;
    private final SpaceDirectory spaces;
    private final TransactionTemplate tx;
    private final Clock clock;

    AlertEngine(RuleStore rules, AlertStore alerts, RuleSignals signals, AlertTransitions transitions, SpaceDirectory spaces,
                PlatformTransactionManager transactions, Clock clock) {
        this.rules = rules;
        this.alerts = alerts;
        this.signals = signals;
        this.transitions = transitions;
        this.spaces = spaces;
        // Transacción propia por regla: un fallo de alertas nunca deshace el mensaje del nodo que las dispara (INV-02).
        this.tx = new TransactionTemplate(transactions);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** Evalúa todas las reglas habilitadas del espacio en este instante; un fallo de una regla no frena las demás. */
    void evaluateSpace(UUID spaceId, Instant now, RuleSignals.Crossing crossing) {
        ZoneId zone = spaces.timezone(spaceId);
        for (AlertRule rule : rules.enabledForSpace(spaceId)) {
            try {
                tx.executeWithoutResult(s -> evaluateRule(rule, now, crossing, zone));
            } catch (RuntimeException e) {
                LOG.warn("No se pudo evaluar la regla {} del espacio {}", rule.alertRuleId(), spaceId, e);
            }
        }
    }

    void evaluateAll() {
        Instant now = clock.instant();
        for (UUID space : alerts.spacesWithRules()) {
            evaluateSpace(space, now, null);
        }
    }

    private void evaluateRule(AlertRule rule, Instant now, RuleSignals.Crossing crossing, ZoneId zone) {
        AlertRow alert = alerts.activeLocked(rule.spaceId(), rule.alertRuleId()).orElse(null);
        RuleSignals.Reading reading = rule.isVariable() ? signals.read(rule, alert, now, crossing)
                : new RuleSignals.Reading(Signal.UNKNOWN, null);
        apply(rule, alert, reading, now, zone);
    }

    private void apply(AlertRule rule, AlertRow alert, RuleSignals.Reading reading, Instant now, ZoneId zone) {
        boolean quiet = AlertTransitions.quietHours(rule.severity(), now, zone);
        Step step = AlertLifecycle.next(alert == null ? null : alert.snapshot(), reading.signal(), now, rule.exitHoldSeconds(), quiet);
        switch (step) {
            case OPEN -> open(rule, reading.value(), now, quiet);
            case CLOSING -> change(alert, "closing", "closing", now, now, null, quiet);
            case REOPEN -> change(alert, alert.acknowledgedAt() == null ? "open" : "acknowledged", "reopened", null, now, null, quiet);
            case CLOSE -> change(alert, "closed", "closed", alert.closingSince(), now, now, quiet);
            case ESCALATE -> {
                alerts.escalate(alert.alertId(), now);
                transitions.publish(alert.spaceId(), alert.alertId(), "escalated", null, quiet, now);
            }
            case NONE -> {
            }
        }
    }

    /** Un solo episodio por espacio y regla: si el índice único lo rechaza, otro proceso ya abrió la alerta (INV-11). */
    void open(AlertRule rule, Double value, Instant now, boolean quiet) {
        UUID id = UUID.randomUUID();
        if (alerts.insertIfNoneOpen(id, rule, now, value)) {
            transitions.publish(rule.spaceId(), id, "opened", null, quiet, now);
        }
    }

    private void change(AlertRow alert, String state, String name, Instant closingSince, Instant now, Instant closedAt, boolean quiet) {
        alerts.update(alert.alertId(), state, "closing".equals(state) ? closingSince : null, closedAt, now);
        transitions.publish(alert.spaceId(), alert.alertId(), name, null, quiet, now);
    }

    /** El nodo del espacio quedó sin enlace: abre las alertas de silencio de nodo (la permanencia ya la aplicó el enlace, R26). */
    void nodeSilence(UUID spaceId, boolean offline, Instant now) {
        ZoneId zone = spaces.timezone(spaceId);
        List<AlertRule> silence = rules.enabledForSpace(spaceId).stream().filter(r -> "node_silence".equals(r.source())).toList();
        for (AlertRule rule : silence) {
            tx.executeWithoutResult(s -> {
                AlertRow alert = alerts.activeLocked(spaceId, rule.alertRuleId()).orElse(null);
                Signal signal = offline ? Signal.ENTER : Signal.CLEARED;
                apply(rule, alert, new RuleSignals.Reading(signal, null), now, zone);
            });
        }
    }
}
