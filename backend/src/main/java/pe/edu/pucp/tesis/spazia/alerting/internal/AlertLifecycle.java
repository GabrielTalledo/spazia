package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Duration;
import java.time.Instant;

/**
 * Máquina de estados de la alerta (RF-12, INV-11, X-11): abierta → reconocida → en cierre → cerrada. Es una función pura del estado,
 * la señal y el reloj: la permanencia de salida corre con el reloj aunque no lleguen datos (silencio total), de modo que ninguna
 * alerta queda pegada en cierre. Una nueva entrada durante el cierre reabre el mismo episodio, nunca crea otro.
 */
final class AlertLifecycle {

    /** Lectura de la regla en este instante: {@code ENTER} confirma apertura; {@code IN} sigue en condición; {@code BETWEEN} es la banda de histéresis. */
    enum Signal { ENTER, IN, BETWEEN, CLEARED, UNKNOWN }

    enum Step { NONE, OPEN, CLOSING, REOPEN, CLOSE, ESCALATE }

    /** Estado persistido de una alerta no cerrada que la máquina necesita. */
    record Snapshot(String state, Instant closingSince, Instant silencedUntil, Instant escalatedAt, Instant openedAt,
                    int escalationMinutes) {
    }

    private AlertLifecycle() {
    }

    /**
     * Siguiente paso. {@code exitHoldSeconds} es la permanencia de salida y {@code quiet} el silencio nocturno de severidad baja o media
     * (DLT-015): ambos solo difieren el escalamiento, nunca ocultan la alerta (INV-10).
     */
    static Step next(Snapshot a, Signal signal, Instant now, int exitHoldSeconds, boolean quiet) {
        if (a == null) {
            return signal == Signal.ENTER ? Step.OPEN : Step.NONE;
        }
        if ("closing".equals(a.state())) {
            if (signal == Signal.ENTER || signal == Signal.IN) {
                return Step.REOPEN;
            }
            return !now.isBefore(a.closingSince().plusSeconds(exitHoldSeconds)) ? Step.CLOSE : Step.NONE;
        }
        if (signal == Signal.CLEARED) {
            return Step.CLOSING;
        }
        boolean silenced = a.silencedUntil() != null && now.isBefore(a.silencedUntil());
        boolean due = !now.isBefore(a.openedAt().plus(Duration.ofMinutes(a.escalationMinutes())));
        return "open".equals(a.state()) && a.escalatedAt() == null && due && !silenced && !quiet ? Step.ESCALATE : Step.NONE;
    }
}
