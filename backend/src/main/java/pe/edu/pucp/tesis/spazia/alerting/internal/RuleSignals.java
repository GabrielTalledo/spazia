package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.internal.AlertLifecycle.Signal;
import pe.edu.pucp.tesis.spazia.shared.OccupancySnapshot;
import pe.edu.pucp.tesis.spazia.shared.OccupancyView;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView;
import pe.edu.pucp.tesis.spazia.telemetry.ReadingsView.Minute;

/**
 * Lee de {@code telemetry} y {@code occupancy} lo que una regla necesita y lo reduce a una {@link Signal} (RF-12, F-02, DLT-007).
 * La apertura exige 2 de los 3 últimos minutos en condición, con el último en condición y la permanencia cumplida; el cruce del nodo
 * (2 de 3 lecturas de 10 s) la adelanta cuando la regla no pide permanencia (RNF-02). Un dato más viejo que {@link #FRESH} es «sin dato».
 */
@Component
class RuleSignals {

    static final Duration FRESH = Duration.ofSeconds(180);
    private static final int WINDOW_MINUTES = 3;
    private static final int K_OF_N = 2;
    private static final Duration MIN_LOOKBACK = Duration.ofMinutes(6);

    /** Cruce informado por el nodo, ya validado contra la variable y la dirección de la regla. */
    record Crossing(String variable, String direction, double value) {
    }

    private final ReadingsView readings;
    private final OccupancyView occupancy;
    private final SpaceDirectory spaces;

    RuleSignals(ReadingsView readings, OccupancyView occupancy, SpaceDirectory spaces) {
        this.readings = readings;
        this.occupancy = occupancy;
        this.spaces = spaces;
    }

    /** Señal de la regla; {@code openedAt} nulo si no hay alerta (solo entonces cuenta el cruce) y el valor que la motiva en {@link Reading}. */
    record Reading(Signal signal, Double value) {
    }

    Reading read(AlertRule rule, AlertStore.AlertRow alert, Instant now, Crossing crossing) {
        Reading ambient = rule.isVariable() ? ambient(rule, alert, now, crossing) : new Reading(Signal.UNKNOWN, null);
        if (rule.occupancyRatio() == null || !rule.isVariable()) {
            return ambient;
        }
        return new Reading(combine(ambient.signal(), occupancySignal(rule, now)), ambient.value());
    }

    private Reading ambient(AlertRule rule, AlertStore.AlertRow alert, Instant now, Crossing crossing) {
        List<Minute> recent = readings.minutes(rule.spaceId(), rule.variableCode(), now.minus(lookback(rule)), now.plusSeconds(1));
        return decide(rule, recent, alert == null ? null : alert.openedAt(), now, crossing);
    }

    /**
     * Cuánto hacia atrás se lee en cada evaluación, igual en el motor y en el simulador: la permanencia de la regla más 3 minutos de
     * margen y nunca menos de 6, porque la permanencia se mide dentro de lo leído. Son a lo sumo las filas de ese tramo por la clave
     * primaria (AP-06), acotadas por la retención de los minutos.
     */
    static Duration lookback(AlertRule rule) {
        Duration needed = Duration.ofSeconds(rule.holdSeconds()).plusMinutes(WINDOW_MINUTES);
        return needed.compareTo(MIN_LOOKBACK) > 0 ? needed : MIN_LOOKBACK;
    }

    /**
     * Decisión pura sobre los minutos recientes, la misma para el motor y para el simulador de reglas (CAMBIO-019);
     * {@code openedAt} es nulo si la regla no tiene un episodio abierto.
     */
    static Reading decide(AlertRule rule, List<Minute> recent, Instant openedAt, Instant now, Crossing crossing) {
        Instant floor = openedAt == null ? null : openedAt.truncatedTo(ChronoUnit.MINUTES);
        List<Minute> usable = floor == null ? recent : recent.stream().filter(m -> !m.ts().isBefore(floor)).toList();
        Minute last = usable.isEmpty() ? null : usable.get(usable.size() - 1);
        boolean fresh = last != null && !last.ts().isBefore(now.minus(FRESH));
        if (openedAt == null) {
            return open(rule, recent, last, fresh, now, crossing);
        }
        if (!fresh) {
            return new Reading(Signal.UNKNOWN, null);
        }
        Signal s = rule.entered(last.mean()) ? Signal.IN : rule.cleared(last.mean()) ? Signal.CLEARED : Signal.BETWEEN;
        return new Reading(s, last.mean());
    }

    private static Reading open(AlertRule rule, List<Minute> recent, Minute last, boolean fresh, Instant now, Crossing crossing) {
        if (crossing != null && rule.holdSeconds() == 0 && rule.matchesCrossing(crossing.variable(), crossing.direction(), crossing.value())) {
            return new Reading(Signal.ENTER, crossing.value());
        }
        if (!fresh || !rule.entered(last.mean())) {
            return new Reading(fresh ? (rule.cleared(last.mean()) ? Signal.CLEARED : Signal.BETWEEN) : Signal.UNKNOWN, null);
        }
        List<Minute> tail = recent.subList(Math.max(0, recent.size() - WINDOW_MINUTES), recent.size());
        long inside = tail.stream().filter(m -> rule.entered(m.mean())).count();
        boolean confirmed = rule.holdSeconds() > 0 ? !now.isBefore(runStart(rule, recent).plusSeconds(rule.holdSeconds())) : inside >= K_OF_N;
        return new Reading(confirmed ? Signal.ENTER : Signal.IN, last.mean());
    }

    /** Inicio de la racha ininterrumpida de minutos en condición que termina en el último (un hueco de más de 2 minutos la corta). */
    private static Instant runStart(AlertRule rule, List<Minute> minutes) {
        Instant start = minutes.get(minutes.size() - 1).ts();
        for (int i = minutes.size() - 2; i >= 0; i--) {
            Minute m = minutes.get(i);
            if (!rule.entered(m.mean()) || Duration.between(m.ts(), start).compareTo(Duration.ofMinutes(2)) > 0) {
                break;
            }
            start = m.ts();
        }
        return start;
    }

    /** Ocupación frente a la proporción de la capacidad; sale con la histéresis de ocupación del espacio (SD-02, DLT-007). */
    private Signal occupancySignal(AlertRule rule, Instant now) {
        SpaceProfile profile = spaces.profile(rule.spaceId()).orElse(null);
        OccupancySnapshot snap = occupancy.latest(rule.spaceId()).orElse(null);
        if (profile == null || snap == null || snap.count() == null || snap.ts().isBefore(now.minus(FRESH))) {
            return Signal.UNKNOWN;
        }
        double count = snap.count();
        double enter = rule.occupancyRatio() * profile.capacity();
        double leave = (rule.occupancyRatio() - profile.occupancyHysteresis()) * profile.capacity();
        return count >= enter ? Signal.IN : count < leave ? Signal.CLEARED : Signal.BETWEEN;
    }

    /** Sale si cualquiera sale; sin dato de uno no se decide; abre solo con los dos en condición. */
    static Signal combine(Signal ambient, Signal occupancy) {
        if (ambient == Signal.CLEARED || occupancy == Signal.CLEARED) {
            return Signal.CLEARED;
        }
        if (ambient == Signal.UNKNOWN || occupancy == Signal.UNKNOWN) {
            return Signal.UNKNOWN;
        }
        boolean inside = (ambient == Signal.ENTER || ambient == Signal.IN) && occupancy == Signal.IN;
        return inside ? ambient : Signal.BETWEEN;
    }
}
