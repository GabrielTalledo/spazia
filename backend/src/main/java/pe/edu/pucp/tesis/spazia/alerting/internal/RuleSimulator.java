package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Signal;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Snapshot;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/**
 * Reproduce una regla sobre los minutos guardados sin escribir ni publicar nada (CAMBIO-019, ISA-18.2: evaluación previa de la
 * alarma). Decide con las mismas funciones del motor, {@link RuleSignals#decide} y {@link AlertLifecycle#next}, avanzando el reloj
 * minuto a minuto; un minuto se conoce solo cuando ya terminó. No reproduce el cruce adelantado que informa el nodo.
 */
final class RuleSimulator {

    static final int MAX_EPISODES = 100;
    private static final Duration STEP = Duration.ofMinutes(1);

    /** Alarma que la regla habría abierto; {@code closedAt} nulo si seguía abierta al final del periodo. */
    record Episode(Instant openedAt, Instant closedAt, long durationSeconds, Double peakValue) {
    }

    /** Totales de todo el periodo y los últimos {@link #MAX_EPISODES} episodios, del más antiguo al más nuevo. */
    record Result(int sampleCount, int firedCount, long totalSeconds, List<Episode> episodes) {
    }

    private RuleSimulator() {
    }

    /** {@code minutes} viene ordenado por hora e incluye, antes de {@code from}, la ventana que el motor mira hacia atrás. */
    static Result run(AlertRule rule, List<Minute> minutes, Instant from, Instant to) {
        List<Episode> episodes = new ArrayList<>();
        Snapshot open = null;
        Double peak = null;
        int head = 0;
        int tail = 0;
        Duration lookback = RuleSignals.lookback(rule);
        for (Instant now = from.truncatedTo(ChronoUnit.MINUTES).plus(STEP); !now.isAfter(to); now = now.plus(STEP)) {
            while (tail < minutes.size() && !minutes.get(tail).ts().plus(STEP).isAfter(now)) {
                tail++;
            }
            while (head < tail && minutes.get(head).ts().isBefore(now.minus(lookback))) {
                head++;
            }
            RuleSignals.Reading r = RuleSignals.decide(rule, minutes.subList(head, tail), open == null ? null : open.openedAt(), now,
                    null);
            switch (AlertLifecycle.next(open, r.signal(), now, rule.exitHoldSeconds(), false)) {
                case OPEN -> {
                    open = snapshot(rule, "open", null, now);
                    peak = r.value();
                }
                case CLOSING -> open = snapshot(rule, "closing", now, open.openedAt());
                case REOPEN -> open = snapshot(rule, "open", null, open.openedAt());
                case CLOSE -> {
                    episodes.add(episode(open.openedAt(), now, now, peak));
                    open = null;
                }
                case ESCALATE, NONE -> {
                }
            }
            if (open != null && r.signal() != Signal.UNKNOWN) {
                peak = worse(rule, peak, r.value());
            }
        }
        if (open != null) {
            episodes.add(episode(open.openedAt(), null, to, peak));
        }
        int samples = (int) minutes.stream().filter(m -> !m.ts().isBefore(from) && m.ts().isBefore(to)).count();
        long total = episodes.stream().mapToLong(Episode::durationSeconds).sum();
        return new Result(samples, episodes.size(), total,
                List.copyOf(episodes.subList(Math.max(0, episodes.size() - MAX_EPISODES), episodes.size())));
    }

    /** El escalamiento no abre ni cierra: se da por hecho para que la máquina no lo proponga. */
    private static Snapshot snapshot(AlertRule rule, String state, Instant closingSince, Instant openedAt) {
        return new Snapshot(state, closingSince, null, openedAt, openedAt, rule.escalationMinutes());
    }

    private static Episode episode(Instant openedAt, Instant closedAt, Instant end, Double peak) {
        return new Episode(openedAt, closedAt, Duration.between(openedAt, end).toSeconds(), peak);
    }

    /** El valor más alejado del límite: el mayor, el menor o el que más sale del rango, según la condición. */
    private static Double worse(AlertRule rule, Double peak, Double value) {
        if (peak == null || value == null) {
            return peak == null ? value : peak;
        }
        return excess(rule, value) > excess(rule, peak) ? value : peak;
    }

    private static double excess(AlertRule rule, double v) {
        return switch (rule.operator()) {
            case "above" -> v;
            case "below" -> -v;
            default -> Math.max(rule.thresholdLow() - v, v - rule.thresholdHigh());
        };
    }
}
