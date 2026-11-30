package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.util.Map;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.devices.LocalAlarms;

/**
 * Alarma local por regla (FE-100, F-02): al abrirse una alerta cuya regla la pide, avisa en la pantalla del nodo (y con sonido si es
 * {@code display_sound}); al cerrarse, la pantalla vuelve al estado normal. Corre tras confirmar la transacción de la alerta, con el
 * registro de publicaciones de Spring Modulith; la reentrega no duplica porque {@code devices} es idempotente por episodio.
 */
@Component
class LocalAlarmListener {

    /** Severidad de la alerta (low, medium, high) → severidad del aviso en pantalla (command.v1). */
    private static final Map<String, String> SEVERITY = Map.of("low", "info", "medium", "warning", "high", "critical");
    /** Severidad de la alerta → tipo de mensaje del aviso (command.v1 {@code style}, CAMBIO-017). */
    static final Map<String, String> STYLE = Map.of("low", "caution", "medium", "warning", "high", "alert");
    private static final Map<String, String> TEXT = Map.of(
            "low", "Aviso: hay una condición fuera de lo habitual en este espacio.",
            "medium", "Alerta en este espacio: tome precauciones.",
            "high", "Alerta alta en este espacio: siga las indicaciones del personal.");

    private final RuleStore rules;
    private final LocalAlarms alarms;

    LocalAlarmListener(RuleStore rules, LocalAlarms alarms) {
        this.rules = rules;
        this.alarms = alarms;
    }

    @ApplicationModuleListener
    void on(AlertChanged e) {
        if ("closed".equals(e.change())) {
            alarms.clear(e.spaceId(), e.alertId());
            return;
        }
        if (!"opened".equals(e.change()) || e.alertRuleId() == null) {
            return;
        }
        rules.find(e.spaceId(), e.alertRuleId())
                .filter(rule -> !"none".equals(rule.localAlarm()))
                .ifPresent(rule -> alarms.raise(e.spaceId(), e.alertId(), SEVERITY.getOrDefault(e.severity(), "warning"),
                        STYLE.getOrDefault(e.severity(), "warning"), TEXT.getOrDefault(e.severity(), TEXT.get("medium")),
                        "display_sound".equals(rule.localAlarm())));
    }
}
